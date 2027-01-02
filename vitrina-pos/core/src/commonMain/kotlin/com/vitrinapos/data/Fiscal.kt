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

/** Es del ambiente [env] de la DGII. Lo guardado sin ambiente (equipos anteriores) cuenta como del ambiente actual. */
fun EcfDoc.inEnv(env: String) = this.env.isEmpty() || this.env == env
fun FiscalSequence.inEnv(env: String) = this.env.isEmpty() || this.env == env
fun com.vitrinapos.db.EcfVoid.inEnv(env: String) = this.env.isEmpty() || this.env == env

/** Comprobante vigente de una venta: el último que no es nota de crédito ni fue reemplazado al volver a emitirlo (2.7c). */
fun List<EcfDoc>.mainEcf(): EcfDoc? = lastOrNull { it.type != 34L && it.replacedBy.isEmpty() } ?: firstOrNull { it.type != 34L }

/** Estado de una anulación de e-NCF ante la DGII (2.7c). */
object EcfVoidStatus {
    const val PENDING = "PENDING"
    const val DONE = "DONE"
    const val ERROR = "ERROR"
    fun label(s: String) = when (s) { PENDING -> "Por enviar"; DONE -> "Anulados"; ERROR -> "Con error"; else -> s }
}

/** Por qué se anulan unos números e-NCF (2.7c). */
object EcfVoidReason {
    /** Firmado sin conexión para una venta que ya estaba registrada con otro comprobante. */
    const val ORPHAN = "ORPHAN"
    /** El equipo salió del negocio (cerró la sesión o lo quitaron) con números reservados sin usar. */
    const val RELEASE = "RELEASE"
    /** La secuencia venció con números sin usar. */
    const val EXPIRED = "EXPIRED"
    /** El comprobante con error se volvió a emitir con otro número: el primero no llegó a la DGII. */
    const val REPLACED = "REPLACED"
    fun label(s: String) = when (s) {
        ORPHAN -> "Venta ya registrada con otro comprobante"; RELEASE -> "Reservados por un equipo que salió"
        EXPIRED -> "Secuencia vencida"; REPLACED -> "Comprobante vuelto a emitir"; else -> s
    }
}

/** Aviso de facturación electrónica para el administrador (2.7c): certificado o secuencias por vencer o por agotarse. */
data class FiscalAlert(val danger: Boolean, val title: String, val text: String)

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
/** Fecha en que el asistente recuerda subir el certificado. */
const val CERT_REMIND_KEY = "cert.remind"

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
        // Un certificado vencido (o que todavía no vale) no se instala: todo lo que firme la DGII lo rechaza.
        val now = Time.now()
        if (now > cert.notAfter) throw FiscalException("Este certificado venció el ${Time.date(cert.notAfter)}. Pide la renovación a tu proveedor y sube el certificado nuevo.")
        if (now < cert.notBefore) throw FiscalException("Este certificado todavía no es válido: empieza el ${Time.date(cert.notBefore)}. Revisa la fecha y la hora de este equipo.")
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

    /** Firma con el certificado de este equipo. Nunca firma con un certificado vencido (o que todavía no vale). */
    fun sign(xml: String) = cert().also { c -> certProblem(c, Time.now())?.let { throw FiscalException(it) } }.sign(xml)

    /** Por qué el certificado de este equipo no sirve ahora (vencido o todavía no válido); null si sirve o no hay. */
    fun certProblem(now: Long = Time.now()): String? = cached?.let { certProblem(it, now) }

    private fun certProblem(c: FiscalCertificate, now: Long): String? = when {
        c.isValidAt(now) -> null
        now > c.notAfter -> "El certificado digital venció el ${Time.date(c.notAfter)}: no se puede firmar. Renuévalo con tu proveedor y súbelo en Facturación electrónica → Certificado."
        else -> "El certificado digital todavía no es válido (empieza el ${Time.date(c.notBefore)}): no se puede firmar. Revisa la fecha y la hora de este equipo."
    }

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
    /** Ambiente actual tal como se guarda en cada comprobante y secuencia. */
    private val envName: String get() = env.name

    /**
     * Por qué no se puede pasar al ambiente [newEnv] ahora (null = se puede): hay comprobantes del ambiente actual
     * sin terminar de enviar a la DGII. Así nada de pruebas se queda a medias ni llega a producción.
     */
    fun envChangeProblem(newEnv: String): String? {
        val cur = env
        if (DgiiEnv.of(newEnv) == cur) return null
        val n = db.fiscalQueries.pendingDocsOf(cur.name).executeAsList().size
        if (n == 0) return null
        val what = if (n == 1) "hay 1 comprobante" else "hay $n comprobantes"
        return "No se puede cambiar de ambiente: $what de ${cur.title} sin terminar de enviar a la DGII. " +
            "Envíalos primero (Comprobantes e-CF → Enviar ahora) y vuelve a intentarlo."
    }

    /**
     * Antes de guardar otro ambiente (dentro de la transacción de la configuración). Lo que no tenía ambiente queda
     * como del ambiente que se deja: al pasar a producción se empieza limpio y nada de pruebas se envía ni gasta números.
     */
    fun beforeEnvChange(newEnv: String) {
        val cur = envName
        if (DgiiEnv.of(newEnv).name == cur) return
        envChangeProblem(newEnv)?.let { throw FiscalException(it) }
        db.fiscalQueries.stampDocEnv(cur)
        db.fiscalQueries.stampSequenceEnv(cur)
        db.fiscalQueries.stampVoidEnv(cur)
    }

    // ---------------- Números e-NCF ----------------

    private fun usedKey(blockId: Long) = "ecf.used.$blockId"

    /** Siguiente número del bloque de este equipo (dentro de una transacción). Pide bloque nuevo si este equipo es el principal. */
    fun takeNumber(type: EcfType, now: Long): Pair<String, Long?> {
        val dev = repo.deviceId
        repeat(2) {
            for (b in db.fiscalQueries.blocksFor(dev, type.code.toLong()).executeAsList().filter { it.inEnv(envName) }) {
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
        // Solo los del ambiente del bloque: un número usado en pruebas sigue libre en producción.
        val max = db.fiscalQueries.maxUsedBetweenIn(Ecf.encf(type, b.fromNo), Ecf.encf(type, b.toNo), b.env.ifEmpty { envName }).executeAsOneOrNull()?.max
        return max?.drop(type.prefix.length)?.toLongOrNull() ?: (b.fromNo - 1)
    }

    /** Reserva un bloque del rango autorizado (solo en el principal). Devuelve el id del bloque. */
    fun reserveLocal(type: Int, deviceId: String, size: Int, now: Long): Long? {
        for (range in db.fiscalQueries.ranges().executeAsList().filter { it.type == type.toLong() && it.inEnv(envName) }) {
            if (range.expiresAt != null && range.expiresAt < now) continue
            val next = (db.fiscalQueries.blocksOfRange(range.id).executeAsList().maxOfOrNull { it.toNo } ?: (range.fromNo - 1)) + 1
            if (next > range.toNo) continue
            val to = minOf(range.toNo, next + size - 1)
            db.fiscalQueries.insertSequence(type.toLong(), next, to, range.expiresAt, deviceId, range.id, now, range.env.ifEmpty { envName })
            return db.fiscalQueries.lastSequenceId().executeAsOne()
        }
        return null
    }

    /** Números libres de este equipo para un tipo. */
    fun freeNumbers(type: EcfType, now: Long = Time.now()): Long =
        db.fiscalQueries.blocksFor(repo.deviceId, type.code.toLong()).executeAsList()
            .filter { it.inEnv(envName) && (it.expiresAt == null || it.expiresAt >= now) }
            .sumOf { b -> b.toNo - maxOf(repo.metaGet(usedKey(b.id))?.toLongOrNull() ?: (b.fromNo - 1), usedInDocs(type, b)) }

    /**
     * Si se puede facturar con ese tipo ahora: este equipo tiene números libres o queda algo por repartir de un rango
     * autorizado (vigente y del ambiente actual). Vitrina Pedidos lo usa para elegir solo el crédito fiscal al cobrar.
     */
    fun hasNumbers(type: EcfType, now: Long = Time.now()): Boolean {
        // El E31 (y los demás menos el consumo) lleva la fecha de vencimiento de la secuencia: sin ella no se puede emitir.
        val needsExpiry = type != EcfType.CONSUMO
        val free = db.fiscalQueries.blocksFor(repo.deviceId, type.code.toLong()).executeAsList()
            .filter { it.inEnv(envName) && (it.expiresAt == null || it.expiresAt >= now) && (!needsExpiry || it.expiresAt != null) }
            .any { b -> b.toNo > maxOf(repo.metaGet(usedKey(b.id))?.toLongOrNull() ?: (b.fromNo - 1), usedInDocs(type, b)) }
        if (free) return true
        return db.fiscalQueries.ranges().executeAsList().any { r ->
            r.type == type.code.toLong() && r.inEnv(envName) && (r.expiresAt == null || r.expiresAt >= now) && (!needsExpiry || r.expiresAt != null) &&
                (db.fiscalQueries.blocksOfRange(r.id).executeAsList().maxOfOrNull { it.toNo } ?: (r.fromNo - 1)) < r.toNo
        }
    }

    // ---------------- Emisión ----------------

    private fun lineOf(l: CartLine) = EcfLine(l.name, l.code, l.qty, l.price, l.taxable, service = l.service || l.productId == null, rate = l.taxRate)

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
        // Certificado vencido: no se firma. La venta no se guarda y queda en el carrito (como cuando falta el certificado).
        certProblem(now)?.let { throw FiscalException("$it La venta queda en el carrito.") }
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
        ).let { d ->
            // Lo pagado con tarjetas de regalo va como "bonos o certificados de regalo"; lo pagado con el saldo a favor del
            // cliente, igual (es un bono del negocio a nombre del cliente). Dejar el cambio como saldo no cambia la factura.
            val gift = (op.giftPays.sumOf { it.amount } + op.creditPay + op.pointsPay).coerceIn(0, total)
            if (gift == 0L || op.paymentMethod == PaymentMethods.GIFT || op.paymentMethod == PaymentMethods.SALDO || op.paymentMethod == Loyalty.METHOD) d
            else d.copy(payments = listOf(EcfPayment(EcfPay.fromMethod(op.paymentMethod), total - gift), EcfPayment(EcfPay.GIFT, gift)).filter { it.amount > 0 })
        }.let { d ->
            // Lo pagado en línea con tarjeta (depósito de la reserva) va como "tarjeta".
            val pre = op.prepaid.sumOf { id -> db.paymentQueries.byId(id).executeAsOneOrNull()?.amount ?: 0L }.coerceIn(0, total)
            if (pre == 0L) d else {
                val rest = d.payments.toMutableList()
                var cut = pre
                for (i in rest.indices) { val take = minOf(cut, rest[i].amount); rest[i] = rest[i].copy(amount = rest[i].amount - take); cut -= take; if (cut == 0L) break }
                d.copy(payments = (rest + EcfPayment(EcfPay.CARD, pre)).filter { it.amount > 0 }.groupBy { it.form }.map { (f, l) -> EcfPayment(f, l.sumOf { it.amount }) })
            }
        }.let { d ->
            // Pago combinado (Caja y bancos): cada forma con su monto, en el orden en que se cobró, más lo pagado con tarjetas
            // de regalo (bonos) y en línea (tarjeta). Las formas iguales se suman; el XSD admite hasta 7.
            if (op.pays.size <= 1) d else {
                val gift = (op.giftPays.sumOf { it.amount } + op.creditPay + op.pointsPay).coerceIn(0, total)
                val pre = op.prepaid.sumOf { id -> db.paymentQueries.byId(id).executeAsOneOrNull()?.amount ?: 0L }
                val ins = op.insurance?.covered?.coerceIn(0, total) ?: 0L
                val all = op.pays.map { EcfPayment(EcfPay.fromMethod(it.method), it.amount) } + EcfPayment(EcfPay.GIFT, gift) + EcfPayment(EcfPay.CARD, pre) + EcfPayment(EcfPay.OTHER, ins)
                val credit = op.pays.filter { it.method == PaymentMethods.CREDIT }.sumOf { it.amount }
                val due = if (credit > 0) repo.creditDue(op) else null
                d.copy(
                    payments = all.filter { it.amount > 0 }.groupBy { it.form }.map { (f, l) -> EcfPayment(f, l.sumOf { it.amount }) },
                    creditTerm = credit > 0, paymentDue = due,
                    paymentTerm = due?.let { "${Math.floorDiv(it - now + 43_200_000L, 86_400_000L).coerceAtLeast(0)} días" } ?: d.paymentTerm,
                )
            }
        }.let { d ->
            // Farmacia: lo que cubre la ARS va como "otras formas de pago"; el cliente paga el resto con la suya (1.72).
            val ins = op.insurance?.covered?.coerceIn(0, total) ?: 0L
            if (ins == 0L || op.pays.size > 1) d else d.copy(payments = listOf(EcfPayment(EcfPay.fromMethod(op.paymentMethod), total - ins), EcfPayment(EcfPay.OTHER, ins)).filter { it.amount > 0 })
        }.let { d ->
            // Venta a crédito: tipo de pago "Crédito", fecha límite y plazo; el abono inicial va con su forma de pago (2.8).
            if (op.paymentMethod != PaymentMethods.CREDIT) d else {
                val down = op.received.coerceIn(0, total)
                val due = repo.creditDue(op)
                d.copy(
                    creditTerm = true, paymentDue = due, paymentTerm = "${Math.floorDiv(due - now + 43_200_000L, 86_400_000L).coerceAtLeast(0)} días",
                    payments = listOf(EcfPayment(EcfPay.fromMethod(op.downMethod.ifBlank { PaymentMethods.CASH }), down), EcfPayment(EcfPay.CREDIT, total - down)).filter { it.amount > 0 },
                )
            }
        }
        return issue(draft, now)
    }

    /** Nota de crédito E34 que anula una venta ya facturada. */
    /** Nota de crédito E34. [code] 1 = anula la venta completa; 3 = corrige montos (devolución parcial). */
    fun issueCreditNote(sale: Sale, items: List<SaleItem>, original: EcfDoc, reason: String, now: Long, discount: Long = sale.discount, code: Int = 1): EcfIssued {
        val s = settings
        val (encf, _) = takeNumber(EcfType.NOTA_CREDITO, now)
        val lines = items.map { item ->
            val isService = item.productId == null || item.productId.let { db.productQueries.selectById(it).executeAsOneOrNull()?.isService == 1L }
            EcfLine(item.name, item.code, item.qty, item.price, item.taxable == 1L, service = isService, rate = item.taxRate)
        }
        val draft = EcfDraft(
            type = EcfType.NOTA_CREDITO, encf = encf, emitter = emitter(s), buyer = EcfBuyer(original.buyerRnc, original.buyerName),
            lines = Ecf.spreadDiscount(lines, discount), pricesIncludeTax = sale.taxIncluded == 1L, taxRate = s.taxRate,
            issuedAt = now, reference = EcfReference(original.encf, original.signedAt, code, reason.ifBlank { if (code == 1) "Anulación de la venta" else "Devolución" }),
        )
        return issue(draft, now)
    }

    /** Líneas del E41 con sus retenciones: el ITBIS y el ISR de los servicios, con los porcentajes elegidos (precios sin ITBIS). */
    fun purchaseLines(lines: List<PurchaseEcfLine>, rate: Double, itbisPct: Int, isrPct: Int): List<EcfLine> = lines.map { l ->
        val amount = l.amount
        val itbis = if (l.taxable) Math.round(amount * rate / 100.0) else 0L
        EcfLine(l.name.trim(), "", l.qty, l.price, l.taxable, service = l.service,
            itbisRet = if (l.service) Math.round(itbis * itbisPct.coerceIn(0, 100) / 100.0) else 0L,
            isrRet = if (l.service) Math.round(amount * isrPct.coerceIn(0, 100) / 100.0) else 0L)
    }

    private fun requireSigner() { if (cloudMode && cached == null) throw FiscalException(NO_COPY) }

    /** Comprobante de compras (E41) a quien vende o da un servicio sin comprobante. */
    fun issuePurchase(op: Op.IssuePurchaseEcf, now: Long): EcfIssued {
        requireSigner()
        val s = settings
        val id = TaxId.digits(op.idNumber)
        if (id.length != 11 && id.length != 9) throw FiscalException("Escribe la cédula del suplidor (11 dígitos)")
        if (op.name.isBlank()) throw FiscalException("Escribe el nombre del suplidor")
        if (op.lines.isEmpty() || op.lines.any { it.name.isBlank() || it.qty <= 0 || it.price <= 0 }) throw FiscalException("Revisa el detalle: cada línea necesita descripción, cantidad y precio")
        val (encf, expires) = takeNumber(EcfType.COMPRAS, now)
        val lines = purchaseLines(op.lines, s.taxRate, op.itbisRetPct, op.isrRetPct)
        val later = op.payMethod.isBlank()
        val draft0 = EcfDraft(
            type = EcfType.COMPRAS, encf = encf, emitter = emitter(s), buyer = EcfBuyer(id, op.name.trim().take(150)), lines = lines,
            pricesIncludeTax = false, taxRate = s.taxRate, issuedAt = now, sequenceExpires = expires, creditTerm = later,
        )
        val total = Ecf.totals(draft0).total
        return issue(draft0.copy(payments = listOf(EcfPayment(if (later) EcfPay.CREDIT else EcfPay.fromMethod(op.payMethod), total))), now)
    }

    /** Comprobante de gasto menor (E43): parqueos, peajes, pasajes y compras pequeñas sin factura. */
    fun issueMinorExpense(concept: String, amount: Long, now: Long): EcfIssued {
        requireSigner()
        val s = settings
        val (encf, expires) = takeNumber(EcfType.GASTOS_MENORES, now)
        val draft = EcfDraft(
            type = EcfType.GASTOS_MENORES, encf = encf, emitter = emitter(s), lines = listOf(EcfLine(concept.trim().take(80), "", 1.0, amount, taxable = false, service = true)),
            pricesIncludeTax = true, taxRate = s.taxRate, issuedAt = now, sequenceExpires = expires,
        )
        return issue(draft, now).copy(buyerName = concept.trim().take(150))
    }

    /** Nota de débito (E33): un cargo adicional sobre una venta ya facturada. [amount] con ITBIS incluido. */
    fun issueDebitNote(original: EcfDoc, concept: String, amount: Long, taxable: Boolean, method: String, now: Long): EcfIssued {
        requireSigner()
        val s = settings
        val (encf, expires) = takeNumber(EcfType.NOTA_DEBITO, now)
        val draft = EcfDraft(
            type = EcfType.NOTA_DEBITO, encf = encf, emitter = emitter(s), buyer = EcfBuyer(original.buyerRnc, original.buyerName),
            lines = listOf(EcfLine(concept.trim().take(80), "", 1.0, amount, taxable, service = true)), pricesIncludeTax = true, taxRate = s.taxRate,
            issuedAt = now, sequenceExpires = expires, payments = listOf(EcfPayment(EcfPay.fromMethod(method), amount)),
            reference = EcfReference(original.encf, original.signedAt, 3, concept.trim()),
        )
        return issue(draft, now)
    }

    private fun issue(draft: EcfDraft, now: Long): EcfIssued {
        val signed = sign(Ecf.xml(draft, now))
        val t = Ecf.totals(draft)
        return EcfIssued(
            type = draft.type.code, encf = draft.encf, xml = signed.xml, securityCode = signed.securityCode, signedAt = now,
            total = t.total, buyerRnc = draft.buyer.rnc, buyerName = draft.buyer.name, reference = draft.reference?.encf ?: "", env = envName,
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
            // Con el ambiente en que se firmó (una caja sin conexión pudo firmarlo antes de un cambio de ambiente).
            e.buyerRnc, e.buyerName, e.reference, deviceId, e.env.ifEmpty { envName }, now, now,
        )
    }

    /** Resumen RFCE a partir del e-CF firmado (cuando lo firmó otra caja). */
    // ---------------- Volver a emitir (2.7c) ----------------

    /**
     * Vuelve a emitir, con un e-NCF nuevo, el comprobante de una venta que la DGII rechazó (o que quedó con error),
     * con el tipo y los datos del cliente corregidos (dentro de la transacción). Devuelve el e-NCF nuevo.
     * El comprobante anterior queda como "Reemplazado por …"; si nunca llegó a la DGII, su número se anula.
     */
    fun reissue(op: Op.ReissueEcf, now: Long): String {
        val old = db.fiscalQueries.docById(op.docId).executeAsOneOrNull() ?: throw FiscalException("No se encontró el comprobante")
        if (old.replacedBy.isNotBlank()) throw FiscalException("Este comprobante ya se volvió a emitir como ${old.replacedBy}")
        if (old.status != EcfStatus.REJECTED && old.status != EcfStatus.ERROR)
            throw FiscalException("Solo se vuelve a emitir un comprobante rechazado por la DGII o con error")
        if (old.type == EcfType.NOTA_CREDITO.code.toLong()) throw FiscalException("Una nota de crédito no se vuelve a emitir desde aquí: haz la devolución de nuevo")
        if (!old.inEnv(envName)) throw FiscalException("Este comprobante es del ambiente ${DgiiEnv.of(old.env).title}: no se vuelve a emitir en ${env.title}")
        val saleId = old.saleId?.takeIf { it > 0 } ?: throw FiscalException("Este comprobante no tiene una venta")
        val sale = db.saleQueries.selectById(saleId).executeAsOneOrNull() ?: throw FiscalException("No se encontró la venta")
        if (sale.status == SaleStatus.VOID) throw FiscalException("La venta está anulada")
        val type = EcfType.of(op.ecfType)
        if (type != EcfType.CONSUMO && type != EcfType.CREDITO_FISCAL && type != EcfType.GUBERNAMENTAL)
            throw FiscalException("Elige consumo, crédito fiscal o gubernamental")
        val rnc = TaxId.digits(op.rnc)
        if (rnc.isNotEmpty() && rnc.length != 9 && rnc.length != 11) throw FiscalException("El RNC debe tener 9 dígitos (o 11 si es cédula)")
        if (type != EcfType.CONSUMO && rnc.isEmpty()) throw FiscalException("Para ${type.short.lowercase()} hace falta el RNC del cliente")
        val s = settings
        val (encf, expires) = takeNumber(type, now)
        val lines = db.saleQueries.itemsBySale(saleId).executeAsList().map { item ->
            val isService = item.productId == null || db.productQueries.selectById(item.productId).executeAsOneOrNull()?.isService == 1L
            EcfLine(item.name, item.code, item.qty, item.price, item.taxable == 1L, service = isService, rate = item.taxRate)
        }
        val draft = EcfDraft(
            type = type, encf = encf, emitter = emitter(s), buyer = if (rnc.isEmpty()) EcfBuyer() else EcfBuyer(rnc, op.name.trim()),
            lines = Ecf.spreadDiscount(lines, sale.discount), pricesIncludeTax = sale.taxIncluded == 1L, taxRate = s.taxRate,
            issuedAt = now, sequenceExpires = expires, payments = listOf(EcfPayment(EcfPay.fromMethod(sale.paymentMethod), sale.total)),
            creditTerm = sale.paymentMethod == PaymentMethods.CREDIT, paymentDue = sale.dueAt?.takeIf { sale.paymentMethod == PaymentMethods.CREDIT && it >= now },
        )
        val issued = issue(draft, now)
        store(issued, saleId, op.deviceId.ifBlank { repo.deviceId }, now)
        db.fiscalQueries.setReplacedBy(issued.encf, now, old.id)
        // Con error y sin TrackId: la DGII no lo tiene registrado; ese número se anula. Antes de mandar la anulación
        // se vuelve a preguntar a la DGII si lo tiene: si lo tiene, no se anula (ver sendVoids).
        if (old.status == EcfStatus.ERROR && old.trackId.isBlank()) {
            old.encf.takeLast(10).toLongOrNull()?.let { n -> queueVoid(old.type.toInt(), n, n, EcfVoidReason.REPLACED, now, old.env.ifEmpty { envName }) }
        }
        return issued.encf
    }

    // ---------------- Anulación de números sin usar (ANECF, 2.7c) ----------------

    /**
     * Anota números para anular ante la DGII (dentro de una transacción). Se salta lo que ya tiene comprobante
     * (eso se corrige con nota de crédito, no se anula) y lo que ya está anotado. Devuelve cuántos números anotó.
     */
    fun queueVoid(type: Int, fromNo: Long, toNo: Long, reason: String, now: Long, env: String = envName): Long {
        if (fromNo > toNo || fromNo < 1) return 0
        val t = EcfType.of(type)
        // Un comprobante vuelto a emitir que nunca llegó a la DGII sí se anula, aunque esté guardado.
        val used = if (reason == EcfVoidReason.REPLACED) emptyList() else db.fiscalQueries.encfsBetweenIn(Ecf.encf(t, fromNo), Ecf.encf(t, toNo), env).executeAsList()
            .mapNotNull { it.drop(t.prefix.length).toLongOrNull() }.map { it to it }
        val voided = db.fiscalQueries.voidsOfTypeIn(type.toLong(), env).executeAsList()
            .filter { it.toNo >= fromNo && it.fromNo <= toNo }.map { it.fromNo to it.toNo }
        var n = 0L
        for ((a, b) in gaps(fromNo, toNo, used + voided)) {
            db.fiscalQueries.insertVoid(type.toLong(), a, b, reason, env, now, now)
            n += b - a + 1
        }
        return n
    }

    /** Tramos de [from]..[to] que no tocan ninguno de [taken]. */
    private fun gaps(from: Long, to: Long, taken: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val out = mutableListOf<Pair<Long, Long>>()
        var next = from
        for ((a, b) in taken.sortedBy { it.first }) {
            if (b < next) continue
            if (a > to) break
            if (a > next) out += next to (a - 1)
            next = maxOf(next, b + 1)
            if (next > to) break
        }
        if (next <= to) out += next to to
        return out
    }

    /**
     * El equipo [deviceId] salió del negocio (cerró la sesión o lo quitaron): sus bloques quedan libres y los números
     * que no usó se anotan para anularlos (dentro de la transacción). Devuelve cuántos números anotó.
     */
    fun releaseDevice(deviceId: String, now: Long): Long {
        if (deviceId.isBlank() || deviceId == repo.deviceId) return 0
        var n = 0L
        for (b in db.fiscalQueries.allBlocks().executeAsList().filter { it.deviceId == deviceId }) {
            val used = usedInDocs(EcfType.of(b.type.toInt()), b)
            n += queueVoid(b.type.toInt(), used + 1, b.toNo, EcfVoidReason.RELEASE, now, b.env.ifEmpty { envName })
            db.fiscalQueries.releaseBlock(b.id)
        }
        return n
    }

    /**
     * Secuencias vencidas hace más de 72 h (el plazo para enviar lo firmado sin conexión): sus números sin usar se anulan.
     * Se revisa una vez al día.
     */
    private fun voidExpired(now: Long) {
        val day = Ecf.day(now)
        if (repo.metaGet(EXPIRED_CHECK_KEY) == day) return
        synchronized(repo.writeLock) {
            db.transaction {
                for (r in db.fiscalQueries.ranges().executeAsList().filter { it.inEnv(envName) }) {
                    val exp = r.expiresAt ?: continue
                    if (now < exp + CONTINGENCY_MS || repo.metaGet("anecf.rango.${r.id}") == "1") continue
                    queueVoid(r.type.toInt(), r.fromNo, r.toNo, EcfVoidReason.EXPIRED, now)
                    // Los bloques de esa secuencia ya no cuentan para ningún equipo.
                    db.fiscalQueries.blocksOfRange(r.id).executeAsList().filter { !it.deviceId.startsWith("baja:") }.forEach { db.fiscalQueries.releaseBlock(it.id) }
                    repo.metaPut("anecf.rango.${r.id}", "1")
                }
                repo.metaPut(EXPIRED_CHECK_KEY, day)
            }
        }
        repo.driver.notifyListeners("ecfVoid", "fiscalSequence")
    }

    private fun voidDue(v: com.vitrinapos.db.EcfVoid, now: Long) = v.attempts == 0L || now - v.updatedAt >= minOf(v.attempts * 60_000L, 3_600_000L)

    /** Manda a la DGII las anulaciones pendientes, todas en un solo ANECF. Devuelve cuántas cambiaron. */
    private fun sendVoids(now: Long): Int {
        val env = envName
        val rnc = emitter().rnc
        val pending = db.fiscalQueries.pendingVoids().executeAsList().filter { it.inEnv(env) && voidDue(it, now) }
            .filter { v -> v.reason != EcfVoidReason.REPLACED || !replacedIsAtDgii(v, rnc, env, now) }
        if (pending.isEmpty()) return 0
        // Hasta 8 tipos por archivo (uno por línea) y 10,000 tramos por tipo.
        val batch = pending.groupBy { it.type }.entries.take(8).flatMap { it.value.take(10_000) }
        val ranges = batch.map { v -> val t = EcfType.of(v.type.toInt()); Triple(t, Ecf.encf(t, v.fromNo), Ecf.encf(t, v.toNo)) }
        val xml = sign(Ecf.anecf(rnc, ranges, now)).xml
        fun mark(status: String, msg: String, tries: Long) {
            synchronized(repo.writeLock) { db.transaction { batch.forEach { db.fiscalQueries.setVoidStatus(status, msg.take(500), tries, now, it.id) } } }
            repo.driver.notifyListeners("ecfVoid")
        }
        try {
            val r = dgii().voidRanges("${rnc}ANECF${Ecf.compactStamp(now)}.xml", xml)
            mark(EcfVoidStatus.DONE, r.message, 1)
        } catch (e: DgiiException) {
            if (e.retry) { mark(EcfVoidStatus.PENDING, e.message ?: "", 1); throw e }
            mark(EcfVoidStatus.ERROR, e.message ?: "La DGII no aceptó la anulación", 1)
        }
        return batch.size
    }

    /**
     * Un comprobante vuelto a emitir solo se anula si la DGII no lo tiene: nunca se anula un número que un cliente
     * ya tiene y que la DGII recibió. Si lo tiene, la anulación queda "Con error" para revisarla. Sin conexión, se lanza
     * el error y se pregunta en la próxima vuelta.
     */
    private fun replacedIsAtDgii(v: com.vitrinapos.db.EcfVoid, rnc: String, env: String, now: Long): Boolean {
        val t = EcfType.of(v.type.toInt())
        val encf = Ecf.encf(t, v.fromNo)
        val doc = db.fiscalQueries.docByEncfIn(encf, env).executeAsOneOrNull()
        val atDgii = if (doc != null && doc.summaryXml.isNotBlank()) dgii().rfceStatus(rnc, encf, doc.securityCode).status != DgiiStatus.NOT_FOUND
        else dgii().trackIds(rnc, encf).isNotEmpty()
        if (atDgii) {
            synchronized(repo.writeLock) {
                db.fiscalQueries.setVoidStatus(EcfVoidStatus.ERROR, "La DGII ya tiene el comprobante $encf: no se anula. Revísalo antes de volver a intentarlo.", 1, now, v.id)
            }
            repo.driver.notifyListeners("ecfVoid")
        }
        return atDgii
    }

    /** Hay anulaciones por enviar (del ambiente actual) o toca revisar las secuencias vencidas. */
    private fun voidWork(now: Long) =
        repo.metaGet(EXPIRED_CHECK_KEY) != Ecf.day(now) || db.fiscalQueries.pendingVoids().executeAsList().any { it.inEnv(envName) && voidDue(it, now) }

    // ---------------- Avisos (2.7c) ----------------

    /** Avisos para el administrador: certificado o secuencias que vencen en 30 días o menos, o con el 10 % de números o menos. */
    fun alerts(now: Long = Time.now()): List<FiscalAlert> {
        // "Recordármelo en 3 días" del asistente de certificación, mientras no haya certificado.
        val remind = repo.metaGet(CERT_REMIND_KEY)?.toLongOrNull()
        val noCert = if (cloudMode) cloudCert == null else cached == null
        if (remind != null && now >= remind && noCert) return listOf(FiscalAlert(false, "¿Ya tienes tu certificado digital?",
            "Súbelo en Facturación electrónica → Certificarme con la DGII para seguir con las pruebas."))
        if (!active) return emptyList()
        val out = mutableListOf<FiscalAlert>()
        // La DGII no aceptó el certificado al pedir la sesión: nada se envía hasta corregirlo.
        if (!cloudMode && repo.metaGet(AUTH_KEY).orEmpty().isNotBlank()) out += FiscalAlert(true, "La DGII no aceptó el certificado",
            "Revisa que no esté vencido y que sea el registrado en la DGII. Los comprobantes siguen pendientes y se envían solos cuando se corrija.")
        val certEnd = if (cloudMode) cloudCert?.notAfter else cached?.notAfter
        if (certEnd != null) {
            val days = Math.floorDiv(certEnd - now, DAY_MS)
            if (certEnd < now) out += FiscalAlert(true, "El certificado digital venció",
                "Venció el ${Time.date(certEnd)}: no se puede facturar. Renuévalo con tu proveedor y súbelo en Facturación electrónica → Certificado.")
            else if (days <= ALERT_DAYS) out += FiscalAlert(days <= 7, "El certificado digital vence ${inDays(days)}",
                "Vence el ${Time.date(certEnd)}. Renuévalo con tu proveedor y súbelo en Facturación electrónica → Certificado.")
        }
        val all = db.fiscalQueries.ranges().executeAsList().filter { it.inEnv(envName) }
        val blocks = db.fiscalQueries.allBlocks().executeAsList().filter { it.inEnv(envName) }
        for ((code, ranges) in all.groupBy { it.type }) {
            val t = EcfType.of(code.toInt())
            val name = "${t.short.lowercase()} (${t.prefix})"
            val alive = ranges.filter { it.expiresAt == null || it.expiresAt >= now }
            val ask = "Pide más en la Oficina Virtual de la DGII y regístralas en Facturación electrónica → Secuencias."
            if (alive.isEmpty()) {
                // Se avisa durante 30 días; después se deja de insistir (hay tipos que el negocio casi no usa).
                val last = ranges.mapNotNull { it.expiresAt }.maxOrNull() ?: continue
                if (now - last <= ALERT_DAYS * DAY_MS) out += FiscalAlert(true, "Las secuencias de $name vencieron", "No se puede facturar ${t.short.lowercase()}. $ask")
                continue
            }
            val total = alive.sumOf { it.toNo - it.fromNo + 1 }
            val free = alive.sumOf { r ->
                val own = blocks.filter { it.parentId == r.id }
                val lastDoc = db.fiscalQueries.maxUsedBetweenIn(Ecf.encf(t, r.fromNo), Ecf.encf(t, r.toNo), envName).executeAsOneOrNull()?.max?.drop(t.prefix.length)?.toLongOrNull()
                val tail = r.toNo - maxOf(own.maxOfOrNull { it.toNo } ?: (r.fromNo - 1), lastDoc ?: (r.fromNo - 1))
                tail + own.filter { !it.deviceId.startsWith("baja:") }.sumOf { b -> (b.toNo - usedInDocs(t, b)).coerceAtLeast(0) }
            }
            if (free <= 0) out += FiscalAlert(true, "Se acabaron los números de $name", ask)
            else if (free * 10 <= total) out += FiscalAlert(false, "Quedan pocos números de $name",
                "Quedan ${"%,d".format(free)} de ${"%,d".format(total)}. $ask")
            val end = if (alive.any { it.expiresAt == null }) null else alive.maxOf { it.expiresAt!! }
            if (end != null && free > 0) {
                val days = Math.floorDiv(end - now, DAY_MS)
                if (days <= ALERT_DAYS) out += FiscalAlert(days <= 7, "Las secuencias de $name vencen ${inDays(days)}", "Vencen el ${Time.date(end)}. $ask")
            }
        }
        return out.sortedByDescending { it.danger }
    }

    private fun inDays(days: Long) = when { days <= 0 -> "hoy"; days == 1L -> "mañana"; else -> "en $days días" }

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
        // Se reconstruyen líneas equivalentes para obtener los mismos totales (una por tasa: 18 % y 16 % pueden ir juntas).
        val byRate = listOf(1 to 18.0, 2 to 16.0, 3 to 0.0).mapNotNull { (i, r) ->
            val base = cents("MontoGravadoI$i")
            if (base > 0) EcfLine("Gravado", "", 1.0, base + cents("TotalITBIS$i"), true, rate = r.takeIf { it > 0 }) else null
        }
        val lines = buildList {
            if (byRate.size > 1) addAll(byRate) else if (taxedBase > 0) add(EcfLine("Gravado", "", 1.0, taxedBase + itbis, true))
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
    fun testConnection(): String {
        certProblem()?.let { throw FiscalException(it) }
        client = null
        try { dgii().token() } catch (e: DgiiException) { if (e.auth) authFailed(); throw e }
        authOk()
        return "La DGII (${env.title}) aceptó el certificado."
    }

    /** La DGII no aceptó el certificado: se avisa al administrador (los comprobantes siguen pendientes). */
    private fun authFailed() {
        _sending.value = AUTH_MSG
        if (repo.metaGet(AUTH_KEY).isNullOrBlank()) repo.metaPut(AUTH_KEY, Time.now().toString())
    }

    /** La DGII volvió a aceptar el certificado: se quita el aviso. */
    private fun authOk() { if (!repo.metaGet(AUTH_KEY).isNullOrBlank()) repo.metaPut(AUTH_KEY, "") }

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
        // Certificado vencido (o que todavía no vale): no se firma ni se envía nada y nada pasa a "Con error";
        // los comprobantes siguen pendientes hasta que se suba un certificado vigente (con espera cada vez mayor).
        certProblem(now)?.let { _sending.value = it; failStreak++; return 0 }
        if (!sendLock.tryLock(2, java.util.concurrent.TimeUnit.MINUTES)) return 0
        try {
            var changed = 0
            var offline = false
            var authFail = false
            // Solo lo del ambiente actual: lo de pruebas nunca se envía a producción (ni al revés).
            for (d in db.fiscalQueries.pendingDocsOf(envName).executeAsList()) {
                if (!due(d, now)) continue
                try {
                    changed += if (d.status == EcfStatus.SIGNED) sendOne(d, now) else checkOne(d, now)
                } catch (e: DgiiException) {
                    if (e.auth) {
                        // La DGII no aceptó el certificado: es del negocio, no de este comprobante. No pasa a "Con error"
                        // ni cuenta como intento; se anota el motivo y se vuelve a probar más tarde.
                        update(d, d.status, d.trackId, AUTH_MSG, now, tries = 0)
                        authFail = true; offline = true; break
                    }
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
                try {
                    changed += sendAnswers(now)
                    changed += verifyReceived(now)
                    changed += sendDeliveries(now)
                } catch (e: DgiiException) {
                    // Solo llega aquí si la DGII no aceptó el certificado.
                    authFail = e.auth; offline = true
                }
            }
            if (!offline) {
                // Números sin usar: se anulan ante la DGII (2.7c).
                try {
                    voidExpired(now)
                    changed += sendVoids(now)
                } catch (e: DgiiException) {
                    if (e.auth) authFail = true
                    if (e.retry && e.http !in 200..299) offline = true
                } catch (e: Exception) {
                    _sending.value = "Anulación de e-NCF: ${e.message ?: e.javaClass.simpleName}"
                }
            }
            if (authFail) authFailed() else if (client?.hasToken == true) authOk()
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
     * Queda "por verificar": no entra a cuentas por pagar ni al 606 hasta que la DGII confirme que existe ([verifyReceived])
     * o el dueño la acepte de todos modos ([acceptUnverified]). Una firma válida no basta: cualquiera puede hacerse un certificado.
     */
    fun storeReceived(r: com.vitrinapos.fiscal.Receptor.Received, xml: String, now: Long): Long? = synchronized(repo.writeLock) {
        if (db.ecfReceivedQueries.byKey(r.issuerRnc, r.encf).executeAsOneOrNull() != null) return null
        val id = db.transactionWithResult {
            db.ecfReceivedQueries.insertToVerify(r.issuerRnc, r.issuerName, r.encf, r.type.toLong(), r.issuedOn, r.subtotal, r.tax, r.total, xml, now)
            db.ecfReceivedQueries.lastId().executeAsOne()
        }
        id.also { repo.driver.notifyListeners("ecfReceived") }
    }

    /** Factura a crédito (tipo de pago 2): entra a cuentas por pagar, con su fecha límite (o a 30 días). Solo una vez. */
    private fun payableFor(r: com.vitrinapos.db.EcfReceived, now: Long) {
        if (r.status == "REJECTED" || db.payableQueries.byReceived(r.id).executeAsList().isNotEmpty()) return
        // Ya entró como compra (desde la factura o a mano con su e-NCF): esa compra tiene su propia cuenta, o se pagó al contado.
        if (r.purchaseId != null || db.inventoryQueries.purchaseByNcf(r.encf, r.issuerRnc).executeAsList().any { it.status == SaleStatus.OK }) return
        if (!Regex("<TipoPago>\\s*2\\s*</TipoPago>").containsMatchIn(r.xml) || r.total <= 0) return
        val due = Payables.parseEcfDate(Regex("<FechaLimitePago>([^<]+)</FechaLimitePago>").find(r.xml)?.groupValues?.get(1))
            ?: (Time.startOfDay(now) + Payables.DEFAULT_DAYS * 86_400_000L + 86_399_000L)
        val supplier = db.supplierQueries.selectAll().executeAsList().firstOrNull { it.docId.filter(Char::isDigit) == r.issuerRnc }
        db.payableQueries.insert(Payables.ECF, supplier?.id, supplier?.name ?: r.issuerName.ifBlank { "RNC ${r.issuerRnc}" }, "e-CF recibido", r.encf,
            null, r.id, r.total, r.total, due, "", "", "", now, now)
    }

    /** Cambia el estado de verificación de una factura recibida; si queda buena (OK o MANUAL), crea su cuenta por pagar. */
    private fun setCheck(id: Long, state: String, note: String, now: Long, attempt: Long) {
        synchronized(repo.writeLock) {
            db.transaction {
                db.ecfReceivedQueries.setCheck(state, note.take(300), now, attempt, id)
                if (state == "OK" || state == "MANUAL") db.ecfReceivedQueries.byId(id).executeAsOneOrNull()?.let { payableFor(it, now) }
            }
        }
        repo.driver.notifyListeners("ecfReceived"); repo.driver.notifyListeners("payable")
    }

    /** ¿Le toca otra consulta a la DGII a esta factura por verificar? (1 min, 5 min, 15 min, 1 h… hasta [VERIFY_DELAYS]). */
    private fun verifyDue(r: com.vitrinapos.db.EcfReceived, now: Long): Boolean {
        val i = r.dgiiCheckAttempts.toInt().coerceIn(0, VERIFY_DELAYS.lastIndex)
        return now - (r.dgiiCheckAt ?: r.receivedAt) >= VERIFY_DELAYS[i]
    }

    private fun toVerify(now: Long) = db.ecfReceivedQueries.toVerify(MAX_VERIFY_ATTEMPTS.toLong()).executeAsList().filter { verifyDue(it, now) }

    /**
     * Confirma con la DGII (Consulta Estado e-CF) las facturas recibidas por verificar. Aceptada y con el mismo monto: pasa
     * a cuentas por pagar y al 606. Rechazada, o que la DGII sigue sin tener después de todos los intentos: "La DGII no la
     * confirma". Sin conexión: sigue por verificar (el dueño puede aceptarla de todos modos). Devuelve cuántas cambiaron.
     */
    fun verifyReceived(now: Long = Time.now()): Int {
        var changed = 0
        val buyer = emitter().rnc
        for (r in toVerify(now)) {
            val code = Regex("<(?:\\w+:)?SignatureValue[^>]*>\\s*([^<]{6})").find(r.xml)?.groupValues?.get(1).orEmpty()
            val last = r.dgiiCheckAttempts + 1 >= MAX_VERIFY_ATTEMPTS
            val st = try {
                dgii().ecfState(r.issuerRnc, r.encf, buyer, code)
            } catch (e: DgiiException) {
                if (e.auth) throw e
                setCheck(r.id, "PENDING", "No se pudo consultar a la DGII: ${e.message}", now, 1)
                if (e.retry && e.http !in 200..299) break else continue
            }
            val total = st.total?.trim()?.toBigDecimalOrNull()?.movePointRight(2)?.setScale(0, java.math.RoundingMode.HALF_UP)?.toLong()
            when (st.status) {
                DgiiStatus.ACCEPTED, DgiiStatus.CONDITIONAL ->
                    if (total != null && total != r.total) setCheck(r.id, "FAILED", "El monto no coincide con el que tiene la DGII", now, 1)
                    else setCheck(r.id, "OK", "Confirmada con la DGII", now, 1)
                DgiiStatus.REJECTED -> setCheck(r.id, "FAILED", "La DGII rechazó esta factura", now, 1)
                DgiiStatus.NOT_FOUND ->
                    setCheck(r.id, if (last) "FAILED" else "PENDING", if (last) "La DGII no tiene esta factura" else "La DGII todavía no tiene esta factura", now, 1)
                DgiiStatus.IN_PROCESS -> setCheck(r.id, "PENDING", "La DGII todavía la está procesando", now, 1)
            }
            changed++
        }
        return changed
    }

    /** "Aceptar de todos modos": el dueño confía en una factura que no se pudo confirmar con la DGII. Entra a cuentas por pagar. */
    fun acceptUnverified(op: Op.AnswerReceivedEcf, now: Long) {
        val r = db.ecfReceivedQueries.byId(op.id).executeAsOneOrNull() ?: throw FiscalException("Esa factura recibida no existe")
        if (r.dgiiCheck != "PENDING" && r.dgiiCheck != "FAILED") throw FiscalException("Esta factura ya está aceptada.")
        val who = listOfNotNull(op.user.takeIf { it.isNotBlank() }, Time.dateTime(now)).joinToString(" · ")
        db.ecfReceivedQueries.setCheck("MANUAL", "Aceptada sin confirmar con la DGII · $who".take(300), now, 0, r.id)
        db.ecfReceivedQueries.byId(r.id).executeAsOneOrNull()?.let { payableFor(it, now) }
    }

    /** Respuesta comercial de un cliente a una factura que emitió este negocio. Devuelve false si no es una factura de aquí. */
    fun recordBuyerApproval(a: com.vitrinapos.fiscal.Receptor.Approval, now: Long): Boolean = synchronized(repo.writeLock) {
        if (a.issuerRnc != emitter().rnc) return false
        val doc = db.fiscalQueries.docByEncfIn(a.encf, envName).executeAsOneOrNull() ?: return false
        // Solo el comprador de la factura puede aprobarla o rechazarla.
        if (a.buyerRnc.isBlank() || com.vitrinapos.fiscal.TaxId.digits(doc.buyerRnc) != com.vitrinapos.fiscal.TaxId.digits(a.buyerRnc)) return false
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
        // Rechazada: su cuenta por pagar (si no tiene pagos) se anula.
        if (!op.approve) for (p in db.payableQueries.byReceived(r.id).executeAsList()) {
            if (db.payableQueries.paymentsOf(p.id).executeAsList().none { it.status == CreditStatus.OK }) db.payableQueries.setStatus(Payables.VOID, now, p.id)
        }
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
                if (e.auth) throw e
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
        for (d in deliverable()) {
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

    /** Comprobantes aceptados por entregar al cliente, solo del ambiente actual (uno de pruebas nunca llega a un cliente real). */
    private fun deliverable() = db.fiscalQueries.toDeliver().executeAsList().filter { it.inEnv(envName) }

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
        // Ya se volvió a emitir con otro número (y este puede estar anulado) o es de otro ambiente: no se reenvía.
        if (d.replacedBy.isNotBlank() || !d.inEnv(envName)) return
        val back = if (d.trackId.isNotBlank()) EcfStatus.SENT else EcfStatus.SIGNED
        val now = Time.now()
        synchronized(repo.writeLock) {
            // "Ya le toca": la última anotación queda un día atrás; si se consulta de nuevo, las 72 h cuentan desde ahora.
            db.fiscalQueries.setDocStatus(back, d.trackId, "", 0, if (back == EcfStatus.SENT) now else null, now - REVIEW_RESTART_MS, d.id)
        }
        repo.driver.notifyListeners("ecfDoc")
    }


    /**
     * ¿Hay algo para la DGII (comprobantes por enviar o en proceso, respuestas a suplidores, entregas a clientes o anulaciones)?
     * Lo usa el despachador de la nube para saber qué negocios atender (2.7d).
     */
    fun hasWork(now: Long = Time.now()): Boolean {
        if (!active || cached == null || cloudMode) return false
        return db.fiscalQueries.pendingDocsOf(envName).executeAsList().isNotEmpty() || db.ecfReceivedQueries.pendingAnswers().executeAsList().isNotEmpty() ||
            deliverable().isNotEmpty() || voidWork(now) || db.ecfReceivedQueries.toVerify(MAX_VERIFY_ATTEMPTS.toLong()).executeAsList().isNotEmpty()
    }

    /** Espera hasta la próxima vuelta: 15 s, o más si la DGII no responde (20 s, 40 s… hasta 15 min). */
    fun nextDelay(): Long = if (failStreak > 0) minOf(15_000L shl minOf(failStreak, 6), 900_000L) else 15_000L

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
                        val pending = db.fiscalQueries.pendingDocsOf(envName).executeAsList()
                        val answers = db.ecfReceivedQueries.pendingAnswers().executeAsList()
                        val deliveries = deliverable()
                        if (pending.isNotEmpty() || answers.isNotEmpty() || deliveries.isNotEmpty() || (cached != null && voidWork(Time.now()))) {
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
            val hasRange = db.fiscalQueries.ranges().executeAsList().any { it.type == t.code.toLong() && it.inEnv(envName) }
            if (hasRange && freeNumbers(t) < 10) runCatching { repo.reserveFiscalBlock(t.code) }
        }
    }

    companion object {
        private const val CERT_KEY = "fiscal.cert"
        /** Desde cuándo la DGII no acepta el certificado (vacío = lo acepta). */
        private const val AUTH_KEY = "dgii.auth.falla"
        /** Aviso cuando la DGII no acepta el certificado al pedir la sesión. */
        const val AUTH_MSG = "La DGII no aceptó el certificado: revisa que no esté vencido. Los comprobantes siguen pendientes y se envían solos cuando se corrija."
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
        /** Espera entre consultas a la DGII de una factura recibida por verificar, según cuántas van (unas 48 horas en total). */
        val VERIFY_DELAYS = longArrayOf(0, 60_000, 300_000, 900_000, 3_600_000, 3 * 3_600_000L, 6 * 3_600_000L, 12 * 3_600_000L, 24 * 3_600_000L)
        /** Consultas a la DGII de una factura recibida antes de dejarla "La DGII no la confirma" (si no la tiene) o por verificar. */
        const val MAX_VERIFY_ATTEMPTS = 10
        /** Avisos de certificado y secuencias: desde este número de días antes de vencer (2.7c). */
        const val ALERT_DAYS = 30L
        private const val DAY_MS = 86_400_000L
        private const val EXPIRED_CHECK_KEY = "anecf.revisado"
        /** Al tocar "Reintentar", el comprobante vuelve a estar a tiempo para la siguiente vuelta. */
        private const val REVIEW_RESTART_MS = 86_400_000L
    }
}
