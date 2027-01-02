package com.vitrinapos.data

import com.vitrinapos.fiscal.DgiiEnv
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfBuyer
import com.vitrinapos.fiscal.EcfDraft
import com.vitrinapos.fiscal.EcfLine
import com.vitrinapos.fiscal.EcfPay
import com.vitrinapos.fiscal.EcfPayment
import com.vitrinapos.fiscal.EcfReference
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.fiscal.TaxId
import com.vitrinapos.fiscal.XmlSigner
import kotlinx.serialization.Serializable

/**
 * Asistente de certificación con la DGII: los 9 pasos, en qué va cada uno y la revisión previa
 * (lo que se puede comprobar sin certificado y sin enviar nada a la DGII).
 */
object CertWizard {
    /** Pasos marcados que no estaban en el trámite viejo (se guardan junto a [FiscalSteps]). */
    const val REVIEW = "revision"
    const val APPROVALS = "aprobacion"
    const val PRINTED = "impresa"
    const val URLS = "url"

    enum class State { DONE, NOW, WAIT, TODO, LOCKED }

    data class Step(val n: Int, val title: String, val hint: String, val state: State)

    /** Lo que el asistente necesita saber del negocio para decir en qué paso va. */
    data class Input(
        val marked: Set<String>,
        val emitterOk: Boolean,
        val hasCert: Boolean,
        val certExpires: Long? = null,
        val env: DgiiEnv = DgiiEnv.TEST,
        val review: Review? = null,
        val testsAccepted: Int = 0,
        val testsTotal: Int = 0,
        val hasRanges: Boolean = false,
    )

    fun beforeDone(i: Input) = i.emitterOk && FiscalSteps.REQUEST_SENT in i.marked && FiscalSteps.SIGNER_ROLE in i.marked

    fun steps(i: Input): List<Step> {
        val m = i.marked
        val lock = if (i.hasCert) State.TODO else State.LOCKED
        val needCert = "Necesita el certificado"
        fun st(done: Boolean, otherwise: State = State.TODO) = if (done) State.DONE else otherwise
        val list = listOf(
            Step(1, "Antes de empezar", if (beforeDone(i)) "Listo" else "RNC, OFV y formulario", st(beforeDone(i))),
            Step(2, "Certificado digital",
                if (i.hasCert) i.certExpires?.let { "Vence ${Time.date(it)}" } ?: "Listo" else "Falta: aún no lo tienes",
                if (i.hasCert) State.DONE else State.WAIT),
            Step(3, "Revisión previa",
                i.review?.let { r -> if (r.fails + r.warns == 0) "${r.checks.size} de ${r.checks.size} bien" else "${r.ok} de ${r.checks.size} bien" } ?: "Puedes hacerla ya",
                st(REVIEW in m)),
            Step(4, "Set de pruebas",
                when {
                    FiscalSteps.TESTS_DONE in m -> "Listo"
                    !i.hasCert -> needCert
                    i.testsTotal > 0 -> "${i.testsAccepted} de ${i.testsTotal} aceptados"
                    else -> "Excel del portal de la DGII"
                }, st(FiscalSteps.TESTS_DONE in m, lock)),
            Step(5, "Aprobaciones comerciales", if (APPROVALS in m) "Listo" else if (!i.hasCert) needCert else "Se responden solas", st(APPROVALS in m, lock)),
            Step(6, "Representación impresa", if (PRINTED in m) "Listo" else "PDF de cada tipo", st(PRINTED in m)),
            Step(7, "URL y recepción", if (URLS in m) "Listo" else "La DGII nos envía e-CF", st(URLS in m)),
            Step(8, "Declaración jurada", if (FiscalSteps.SWORN in m) "Firmada" else "En la OFV", st(FiscalSteps.SWORN in m)),
            Step(9, "Pasar a producción",
                if (FiscalSteps.AUTHORIZED in m && i.env == DgiiEnv.PROD) "En producción" else "Secuencias reales",
                st(FiscalSteps.AUTHORIZED in m && i.env == DgiiEnv.PROD)),
        )
        // El paso actual: el primero sin terminar que se puede hacer.
        val now = list.firstOrNull { it.state == State.TODO }?.n
        return list.map { if (it.n == now) it.copy(state = State.NOW) else it }
    }

    fun current(list: List<Step>): Int = list.firstOrNull { it.state == State.NOW }?.n
        ?: list.firstOrNull { it.state == State.WAIT }?.n ?: list.last().n

    fun doneCount(list: List<Step>) = list.count { it.state == State.DONE }

    // ---------------- Revisión previa ----------------

    enum class Level { OK, WARN, FAIL }

    /** Qué se corrige (la app abre la pantalla que corresponde). */
    object Fix { const val EMITTER = "emisor"; const val TAX = "itbis"; const val CLOUD = "nube"; const val CERT = "cert" }

    @Serializable
    data class Check(val group: Int, val title: String, val detail: String, val level: Level, val fix: String? = null)

    @Serializable
    data class Review(val checks: List<Check>, val at: Long, val sentToDgii: Int = 0) {
        val ok get() = checks.count { it.level == Level.OK }
        val warns get() = checks.count { it.level == Level.WARN }
        val fails get() = checks.count { it.level == Level.FAIL }
    }

    const val GROUP_DATA = 0
    const val GROUP_CLOUD = 1

    /** RNC de muestra (dígito verificador correcto) para el comprador de los ensayos. */
    const val SAMPLE_BUYER_RNC = "131880681"

    /** Ensayos que arma la revisión previa: uno por cada tipo que emite Vitrina. */
    fun samples(e: com.vitrinapos.fiscal.EcfEmitter, rate: Double, now: Long): List<EcfDraft> {
        val lines = listOf(
            EcfLine("Artículo con ITBIS", "A-1", 2.0, 59_000, taxable = true),
            EcfLine("Servicio con ITBIS", "S-1", 1.0, 118_000, taxable = true, service = true, discount = 11_800),
            EcfLine("Artículo exento", "E-1", 3.0, 25_000, taxable = false),
        )
        val buyer = EcfBuyer(SAMPLE_BUYER_RNC, "CLIENTE DE PRUEBA SRL")
        val expires = Time.addDays(now, 365)
        val ref = EcfReference(Ecf.encf(EcfType.CREDITO_FISCAL, 1), Time.addDays(now, -2), 3, "Devolución de prueba")
        val pay = listOf(EcfPayment(EcfPay.CASH, 1))
        fun d(t: EcfType, n: Long, b: EcfBuyer = buyer, r: EcfReference? = null) = EcfDraft(
            type = t, encf = Ecf.encf(t, n), emitter = e, buyer = b, lines = lines, pricesIncludeTax = true, taxRate = rate,
            issuedAt = now, sequenceExpires = if (t == EcfType.CONSUMO || t == EcfType.NOTA_CREDITO) null else expires,
            payments = pay, reference = r,
        )
        // Compras (E41): a un suplidor con cédula, con el ITBIS y el ISR del servicio retenidos.
        val purchase = EcfDraft(
            type = EcfType.COMPRAS, encf = Ecf.encf(EcfType.COMPRAS, 1), emitter = e, buyer = EcfBuyer("00113918205", "SUPLIDOR DE PRUEBA"),
            lines = listOf(
                EcfLine("Servicio de reparación", "", 1.0, 500_000, taxable = true, service = true, itbisRet = 90_000, isrRet = 50_000),
                EcfLine("Materiales", "", 6.0, 25_000, taxable = true),
            ), pricesIncludeTax = false, taxRate = rate, issuedAt = now, sequenceExpires = expires,
        )
        // Gastos menores (E43): un parqueo.
        val minor = EcfDraft(
            type = EcfType.GASTOS_MENORES, encf = Ecf.encf(EcfType.GASTOS_MENORES, 1), emitter = e,
            lines = listOf(EcfLine("Parqueo", "", 1.0, 35_000, taxable = false, service = true)), pricesIncludeTax = true, taxRate = rate, issuedAt = now, sequenceExpires = expires,
        )
        return listOf(
            d(EcfType.CREDITO_FISCAL, 1), d(EcfType.CONSUMO, 1, EcfBuyer()), d(EcfType.NOTA_DEBITO, 1, r = ref.copy(code = 3, reason = "")),
            d(EcfType.NOTA_CREDITO, 1, r = ref), purchase, minor, d(EcfType.GUBERNAMENTAL, 1),
        ).map { dr -> dr.copy(payments = listOf(EcfPayment(EcfPay.CASH, Ecf.totals(dr).total))) }
    }

    /**
     * Revisión de lo que no necesita internet: datos del negocio, ensayo de cada tipo y cuadre de impuestos.
     * [schema] valida un XML con los esquemas de la DGII (devuelve el error o null); sin él solo se revisa que el XML esté bien formado.
     */
    fun reviewLocal(s: AppSettings, emitter: com.vitrinapos.fiscal.EcfEmitter, now: Long, schema: ((String) -> String?)? = null): List<Check> = buildList {
        val idOk = TaxId.check(emitter.rnc).valid || (s.fiscalKind == "FISICA" && emitter.rnc.length == 11)
        val missing = buildList {
            if (!idOk) add("RNC o cédula")
            if (emitter.name.isBlank()) add("razón social")
            if (emitter.phone.isBlank()) add("teléfono")
        }
        add(if (missing.isEmpty()) Check(GROUP_DATA, "Datos del negocio completos", "RNC ${TaxId.format(emitter.rnc)} · ${emitter.name}", Level.OK)
            else Check(GROUP_DATA, "Faltan datos del negocio", missing.joinToString(", ").replaceFirstChar { it.uppercase() }, if (idOk && emitter.name.isNotBlank()) Level.WARN else Level.FAIL, Fix.EMITTER))
        add(if (emitter.address.isNotBlank()) Check(GROUP_DATA, "Dirección del negocio", emitter.address.take(60), Level.OK)
            else Check(GROUP_DATA, "Falta la dirección del negocio", "La DGII la exige en el comprobante", Level.FAIL, Fix.EMITTER))
        val rateOk = s.taxRate == 18.0 || s.taxRate == 16.0 || s.taxRate == 0.0
        if (!idOk || emitter.name.isBlank() || emitter.address.isBlank() || !rateOk) {
            add(Check(GROUP_DATA, "Ensayo de comprobantes", "Se hace cuando los datos del negocio estén completos", Level.WARN, Fix.EMITTER))
        } else {
            val drafts = samples(emitter, s.taxRate, now)
            val errors = drafts.mapNotNull { d ->
                val err = runCatching {
                    val xml = Ecf.xml(d, now)
                    XmlSigner.parse(xml)
                    schema?.invoke(xml)
                }.getOrElse { it.message ?: "no se pudo armar" }
                err?.let { "E${d.type.code}: $it" }
            }
            val codes = drafts.joinToString(", ") { it.type.code.toString() }
            add(if (errors.isEmpty()) Check(GROUP_DATA, "Ensayo de los ${drafts.size} tipos de e-CF",
                    "$codes: " + if (schema != null) "estructura válida según la DGII" else "se arman bien", Level.OK)
                else Check(GROUP_DATA, "Ensayo de comprobantes con errores", errors.first().take(140), Level.FAIL))
            val rfce = runCatching {
                val d = drafts[1]
                val xml = Ecf.rfce(d, "ABC123")
                XmlSigner.parse(xml); schema?.invoke(xml)
            }.getOrElse { it.message ?: "no se pudo armar" }
            add(if (rfce == null) Check(GROUP_DATA, "Resumen de consumo (menos de RD$250 mil)", if (schema != null) "Estructura válida según la DGII" else "Se arma bien", Level.OK)
                else Check(GROUP_DATA, "Resumen de consumo con errores", rfce.take(140), Level.FAIL))
            // Cuadre: lo que suman las líneas es lo que dice el total, al centavo.
            val bad = drafts.firstOrNull { d ->
                val t = Ecf.totals(d)
                t.taxedBase + t.itbis + t.exempt != t.total
            }
            add(if (bad == null) Check(GROUP_DATA, "Impuestos y redondeos", "ITBIS ${s.taxRate.toInt()} % y exento: cuadran al centavo", Level.OK)
                else Check(GROUP_DATA, "Los impuestos no cuadran", "Revisa la tasa de ITBIS", Level.FAIL, Fix.TAX))
        }
        if (!rateOk) add(Check(GROUP_DATA, "Tasa de ITBIS no válida", "Debe ser 18 %, 16 % o 0 %", Level.FAIL, Fix.TAX))
    }

    /** Dirección de los servicios del negocio para la DGII (la misma para autenticación, recepción y aprobación). */
    fun receptorBase(cloudUrl: String, rnc: String) = cloudUrl.trimEnd('/') + "/dgii/" + TaxId.digits(rnc)

    const val DGII_CERT_SEED = "https://ecf.dgii.gov.do/certecf/autenticacion/api/autenticacion/semilla"

    /** Revisión de lo que está en internet: los servicios del negocio en la nube y la conexión con la DGII. */
    fun reviewNetwork(cloudUrl: String?, rnc: String, hasCert: Boolean, get: (String) -> Int = ::httpGet): List<Check> = buildList {
        fun timed(url: String): Pair<Int, Long> {
            val t0 = System.currentTimeMillis()
            val code = runCatching { get(url) }.getOrDefault(0)
            return code to (System.currentTimeMillis() - t0)
        }
        val digits = TaxId.digits(rnc)
        if (cloudUrl.isNullOrBlank()) {
            add(Check(GROUP_CLOUD, "Servicios para la DGII", "Necesitan la nube: actívala en Trabajo en red → En la nube", Level.FAIL, Fix.CLOUD))
        } else if (digits.length != 9 && digits.length != 11) {
            add(Check(GROUP_CLOUD, "Servicios para la DGII", "Se publican cuando pongas el RNC del negocio", Level.WARN, Fix.EMITTER))
        } else {
            val base = receptorBase(cloudUrl, digits)
            val host = runCatching { java.net.URI(cloudUrl).host }.getOrNull() ?: cloudUrl
            val (c1, ms1) = timed("$base/fe/autenticacion/api/semilla")
            add(if (c1 == 200) Check(GROUP_CLOUD, "Tus servicios para la DGII responden", "$host · $ms1 ms (autenticación, recepción y aprobación comercial)", Level.OK)
                else Check(GROUP_CLOUD, "Tus servicios para la DGII no responden", if (c1 == 0) "Sin conexión con $host" else "$host respondió $c1", Level.FAIL, Fix.CLOUD))
        }
        val (c2, ms2) = timed(DGII_CERT_SEED)
        add(if (c2 == 200) Check(GROUP_CLOUD, "Conexión con el ambiente de Certificación",
                if (hasCert) "La DGII contesta · $ms2 ms" else "La DGII contesta; falta firmar con tu certificado", Level.OK)
            else Check(GROUP_CLOUD, "La DGII no contesta ahora", if (c2 == 0) "Revisa el internet o prueba más tarde" else "Respondió $c2; prueba más tarde", Level.WARN))
    }

    private fun httpGet(url: String): Int {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 8_000; c.instanceFollowRedirects = true
        return try { c.responseCode.also { runCatching { (if (it < 400) c.inputStream else c.errorStream)?.close() } } } finally { c.disconnect() }
    }
}

/** Línea del comprobante de compras (E41). [price] sin ITBIS, en centavos. */
@Serializable
data class PurchaseEcfLine(val name: String, val qty: Double, val price: Long, val service: Boolean, val taxable: Boolean = true) {
    val amount: Long get() = kotlin.math.round(qty * price).toLong()
}

/** Un caso del set de pruebas de la DGII (una fila del Excel del portal de certificación). */
@Serializable
data class CertTestCase(
    val n: Int,
    val type: Int,
    val encf: String,
    val total: String,
    /** Columna y valor de la fila, tal cual vinieron (solo los que tienen dato). */
    val fields: List<List<String>> = emptyList(),
    /** Fila de la hoja RFCE para las facturas de consumo menores de RD$250 mil. */
    val rfce: List<List<String>>? = null,
    val status: String = CertTests.PENDING,
    val trackId: String = "",
    val message: String = "",
    val securityCode: String = "",
    /** E32 menor de RD$250 mil ya firmado: no se envía, se sube en el portal. */
    val signedE32: String = "",
    val sentAt: Long = 0,
) {
    /** Va como resumen (RFCE): la factura de consumo menor de RD$250 mil. */
    val viaRfce: Boolean get() = type == 32 && (total.toBigDecimalOrNull()?.let { it < java.math.BigDecimal(250_000) } ?: false)
}

/** El set cargado: de comprobantes ("ecf") o de aprobaciones comerciales ("acecf"). */
@Serializable
data class CertTestSet(
    val kind: String,
    val fileName: String,
    val loadedAt: Long,
    val rnc: String,
    val cases: List<CertTestCase>,
    val running: Boolean = false,
) {
    fun count(st: String) = cases.count { it.status == st }
    val accepted get() = cases.count { it.status == CertTests.ACCEPTED || it.status == CertTests.CONDITIONAL }
    val waiting get() = cases.count { it.status == CertTests.SENT }
    val failed get() = cases.count { it.status == CertTests.REJECTED || it.status == CertTests.ERROR }
    /** Sin los datos de cada fila: lo que necesita ver la app. */
    fun light() = copy(cases = cases.map { it.copy(fields = emptyList(), rfce = null, signedE32 = if (it.signedE32.isBlank()) "" else "1") })
}

object CertTests {
    const val ECF = "ecf"
    const val ACECF = "acecf"
    const val PENDING = "PENDIENTE"
    const val SENT = "EN_PROCESO"
    const val ACCEPTED = "ACEPTADO"
    const val CONDITIONAL = "CONDICIONAL"
    const val REJECTED = "RECHAZADO"
    const val ERROR = "ERROR"
    fun label(st: String) = when (st) {
        PENDING -> "Sin enviar"; SENT -> "En proceso"; ACCEPTED -> "Aceptado"; CONDITIONAL -> "Aceptado condicional"
        REJECTED -> "Rechazado"; else -> "Por corregir"
    }
    /** Nombre corto del tipo de e-CF. */
    fun typeName(t: Int) = when (t) {
        31 -> "Crédito fiscal"; 32 -> "Consumo"; 33 -> "Nota de débito"; 34 -> "Nota de crédito"; 41 -> "Compras"
        43 -> "Gastos menores"; 44 -> "Regímenes especiales"; 45 -> "Gubernamental"; 46 -> "Exportaciones"; 47 -> "Pagos al exterior"
        else -> "Tipo $t"
    }
}
