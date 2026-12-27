package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.Repository
import com.vitrinapos.data.TasaDolar
import com.vitrinapos.net.DollarRateInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

// ================= Tasa del dólar automática (maqueta aprobada) =================
// Las direcciones de donde se lee la tasa. Si una cambia, se cambia aquí (nada más depende de ellas).
// OJO: desde el ambiente de desarrollo no hay salida a estas direcciones; los lectores se probaron con ejemplos guardados
// en las pruebas (server/src/test/resources/tasa/). Hay que confirmar en el servidor de verdad que contestan así.

/** Banco Central de la República Dominicana: el Excel de la tasa de referencia del dólar (hoja "Diaria": año, mes, día, compra y venta). */
const val TASA_BANCO_CENTRAL_URL = "https://cdn.bancentral.gov.do/documents/estadisticas/mercado-cambiario/documents/TASA_DOLAR_REFERENCIA_MC.xlsx"
/** Otra fuente de mercado, gratis y sin clave: JSON con las tasas del dólar ("rates": {"DOP": 63.06, …}), una vez al día. */
const val TASA_MERCADO_URL = "https://open.er-api.com/v6/latest/USD"

/** Una fuente de la tasa: de dónde se baja y cómo se lee. [parse] devuelve la tasa de venta en centavos de RD$ por US$1 (null = no se pudo leer). */
interface FuenteTasa {
    val key: String
    val url: String
    fun parse(body: ByteArray): Long?
}

/**
 * "Banco Central · venta": el Excel (.xlsx) que publica el Banco Central con la tasa de referencia de cada día. Se lee sin
 * librerías (un .xlsx es un .zip con XML): la hoja cuyo nombre dice "Diaria" (o, si no hay, las demás en orden), la columna
 * cuyo encabezado dice "Venta" y, de abajo hacia arriba, la primera fila con una tasa que tenga sentido. Si la hoja no
 * tiene ese encabezado, la última fila con dos tasas (compra y venta) y se toma la de la derecha (la venta).
 */
object FuenteBancoCentral : FuenteTasa {
    override val key = TasaDolar.BC
    override val url get() = TASA_BANCO_CENTRAL_URL

    override fun parse(body: ByteArray): Long? {
        val files = unzip(body) ?: return null
        val shared = files["xl/sharedStrings.xml"]?.let(::sharedStrings) ?: emptyList()
        for (path in sheets(files)) {
            val xml = files[path] ?: continue
            venta(rows(xml, shared))?.let { return it }
        }
        return null
    }

    /** Lo de adentro del .xlsx (solo los XML de "xl/", y con un tope por archivo). */
    private fun unzip(body: ByteArray): Map<String, ByteArray>? = runCatching {
        val out = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(body)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && e.name.startsWith("xl/") && (e.name.endsWith(".xml") || e.name.endsWith(".rels"))) {
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    while (true) {
                        val n = z.read(chunk)
                        if (n < 0) break
                        buf.write(chunk, 0, n)
                        if (buf.size() > MAX_PART) throw IOException("Parte del Excel demasiado grande")
                    }
                    out[e.name] = buf.toByteArray()
                }
            }
        }
        out.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun xml(bytes: ByteArray) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        // Nada de entidades ni DTD de afuera (un archivo de internet).
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        isExpandEntityReferences = false
        isXIncludeAware = false
    }.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun Element.children(name: String): List<Element> {
        val list = getElementsByTagNameNS("*", name)
        return (0 until list.length).map { list.item(it) as Element }
    }

    /** Los textos compartidos (las celdas de texto guardan solo su número en esta lista). */
    private fun sharedStrings(bytes: ByteArray): List<String> =
        xml(bytes).documentElement.children("si").map { si -> si.children("t").joinToString("") { it.textContent } }

    /** Las hojas en el orden en que se prueban: primero la "Diaria", después las demás. */
    private fun sheets(files: Map<String, ByteArray>): List<String> {
        val wb = files["xl/workbook.xml"]?.let(::xml) ?: return files.keys.filter { it.startsWith("xl/worksheets/") }.sorted()
        val rels = files["xl/_rels/workbook.xml.rels"]?.let(::xml)?.documentElement?.children("Relationship")
            ?.associate { it.getAttribute("Id") to it.getAttribute("Target") } ?: emptyMap()
        val list = wb.documentElement.children("sheet").mapNotNull { sh ->
            val target = rels[sh.getAttributeNS(REL_NS, "id")] ?: return@mapNotNull null
            sh.getAttribute("name") to (if (target.startsWith("/")) target.drop(1) else "xl/" + target.removePrefix("./"))
        }
        return (list.filter { it.first.contains("diari", true) } + list.filterNot { it.first.contains("diari", true) }).map { it.second }
    }

    /** Las filas de una hoja: columna ("A", "B"…) → número (Double) o texto (String). */
    private fun rows(bytes: ByteArray, shared: List<String>): List<Map<String, Any>> =
        xml(bytes).documentElement.children("row").map { row ->
            row.children("c").mapNotNull { c ->
                val col = c.getAttribute("r").takeWhile { it.isLetter() }.ifEmpty { return@mapNotNull null }
                val v = c.children("v").firstOrNull()?.textContent
                val value: Any = when (c.getAttribute("t")) {
                    "s" -> v?.trim()?.toIntOrNull()?.let { shared.getOrNull(it) } ?: return@mapNotNull null
                    "inlineStr" -> c.children("t").joinToString("") { it.textContent }
                    "str" -> v ?: return@mapNotNull null
                    else -> v?.trim()?.toDoubleOrNull() ?: v ?: return@mapNotNull null
                }
                col to value
            }.toMap()
        }

    private fun colIndex(col: String) = col.fold(0) { n, ch -> n * 26 + (ch.uppercaseChar() - 'A' + 1) }
    private fun sane(v: Any?): Double? = (v as? Double)?.takeIf { Math.round(it * 100) in TasaDolar.SANE }

    /** La tasa de venta más nueva de la hoja (centavos). */
    internal fun venta(rows: List<Map<String, Any>>): Long? {
        val header = rows.indexOfFirst { r -> r.values.any { (it as? String)?.contains("venta", true) == true } }
        if (header >= 0) {
            val col = rows[header].entries.first { (it.value as? String)?.contains("venta", true) == true }.key
            for (r in rows.drop(header + 1).asReversed()) sane(r[col])?.let { return Math.round(it * 100) }
        }
        for (r in rows.asReversed()) {
            val nums = r.entries.sortedBy { colIndex(it.key) }.mapNotNull { sane(it.value) }
            if (nums.size >= 2) return Math.round(nums.last() * 100)
        }
        return null
    }

    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val MAX_PART = 20L * 1024 * 1024
}

/**
 * "Otra fuente de mercado": un JSON público con las tasas del dólar. Lee "rates" → "DOP" (open.er-api.com y parecidos) o
 * "usd" → "dop" (otra API gratis con ese formato), por si se cambia la dirección.
 */
object FuenteMercado : FuenteTasa {
    override val key = TasaDolar.MARKET
    override val url get() = TASA_MERCADO_URL

    override fun parse(body: ByteArray): Long? = runCatching {
        val o = Json.parseToJsonElement(body.decodeToString()).jsonObject
        if (o["result"]?.jsonPrimitive?.contentOrNull == "error") return null
        val v = o["rates"]?.jsonObject?.get("DOP")?.jsonPrimitive?.doubleOrNull
            ?: o["usd"]?.jsonObject?.get("dop")?.jsonPrimitive?.doubleOrNull
            ?: return null
        Math.round(v * 100).takeIf { it in TasaDolar.SANE }
    }.getOrNull()
}

/** Un día de la lista de los últimos 5 del panel ("mar", "mié"… o "hoy") con la tasa leída. */
@Serializable data class TasaDia(val label: String, val rate: Long)

/** La tasa del dólar en Cobros → Ajustes del panel (frames A y B de la maqueta). */
@Serializable
data class TasaAdmin(
    val auto: Boolean, val source: String, val sourceName: String, val margin: Int,
    /** La tasa de ahora (con el margen) y la leída con que se calculó (sin el margen), y cuándo se aplicó. */
    val rate: Long, val base: Long = 0, val appliedAt: Long = 0,
    /** Una tasa leída que saltó 5 % o más (0 = nada): cuánto cambió y cómo quedaría con el margen. */
    val pending: Long = 0, val pendingPct: Double = 0.0, val pendingRate: Long = 0,
    /** Hoy no se pudo leer (y si se vuelve a intentar dentro de una hora). */
    val failed: Boolean = false, val retry: Boolean = false,
    /** La lectura más nueva de la fuente (para "Banco Central hoy: X · Usar esa", con la tasa a mano). */
    val today: Long = 0, val todayAt: Long = 0,
    val days: List<TasaDia> = emptyList(),
)

/** "Usar X" (true) o "Seguir con Y" (false) en el aviso amarillo del panel. */
@Serializable data class TasaDecision(val use: Boolean)

/**
 * Tasa del dólar automática (ver [TasaDolar]): cada pocos minutos se revisa si toca leerla ([tick]); al leerla se guarda la
 * del día (tabla tasa_dolar), se pone en el panel si está "Actualizarla sola cada día" y en cada negocio con "Sola cada día".
 */
class TasaAuto(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("tasa-dolar")
    private val control get() = s.control
    /** Baja lo de una dirección (se cambia en las pruebas: aquí no hay internet hacia las fuentes). */
    var download: (String) -> ByteArray = ::httpGet
    var clock: () -> Long = System::currentTimeMillis
    val fuentes: Map<String, FuenteTasa> = mapOf(TasaDolar.BC to FuenteBancoCentral, TasaDolar.MARKET to FuenteMercado)

    private val client by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build() }
    private fun httpGet(url: String): ByteArray {
        val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(30)).header("User-Agent", "VitrinaPOS").GET().build()
        val r = client.send(req, HttpResponse.BodyHandlers.ofByteArray())
        if (r.statusCode() != 200) throw IOException("respondió ${r.statusCode()}")
        return r.body()
    }

    // ---------- Lo del panel (base central) ----------

    fun auto(): Boolean = control.setting(K_AUTO) == "1"
    fun source(): String = control.setting(K_SOURCE)?.takeIf { it in TasaDolar.sources } ?: TasaDolar.BC
    fun margin(): Int = control.setting(K_MARGIN)?.toIntOrNull()?.coerceIn(0, TasaDolar.MARGIN_MAX) ?: TasaDolar.MARGIN_DEFAULT
    private fun long(k: String) = control.setting(k)?.toLongOrNull() ?: 0L
    private fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(Tenants.ZONE).toLocalDate()
    private fun hour(ms: Long): Int = Instant.ofEpochMilli(ms).atZone(Tenants.ZONE).hour

    /** La lectura de hoy de [src] (null = todavía no). */
    private fun todayReading(src: String, now: Long) = control.dollarRates(src, 1).firstOrNull()?.takeIf { it.day == day(now) }

    /**
     * Cada pocos minutos: de 7:00 a. m. a 12:59 p. m. (hora de RD), si todavía no hay tasa de hoy, se intenta una vez por
     * hora (a las 7:00 y, si falla, a las 8:00, 9:00… hasta las 12:00). Devuelve true si leyó una.
     */
    fun tick(now: Long = clock()): Boolean {
        if (hour(now) !in TasaDolar.HOUR..TasaDolar.LAST_HOUR) return false
        val src = source()
        if (todayReading(src, now) != null) return false
        val last = long(K_TRIED)
        if (last > 0 && day(last) == day(now) && hour(last) == hour(now)) return false
        return readNow(src, now)
    }

    /** Lee la tasa de [src] ahora: la guarda como la de hoy y la pone en el panel y en los negocios. false si no se pudo leer. */
    @Synchronized
    fun readNow(src: String = source(), now: Long = clock()): Boolean {
        control.setSetting(K_TRIED, now.toString())
        val f = fuentes[src] ?: return false
        val rate = runCatching { f.parse(download(f.url)) }.onFailure { log.warn("No se pudo leer la tasa del dólar ({}): {}", src, it.toString()) }.getOrNull()
        if (rate == null || rate !in TasaDolar.SANE) {
            control.setSetting(K_FAILED, now.toString())
            log.warn("Hoy no se pudo leer la tasa del dólar ({}); se sigue con la última", src)
            return false
        }
        control.saveDollarRate(day(now), src, rate, now)
        control.setSetting(K_FAILED, "")
        log.info("Tasa del dólar de hoy ({}): {}", src, TasaDolar.rateText(rate))
        runCatching { panelReading(rate, src, now) }.onFailure { log.error("No se pudo poner la tasa en el panel", it) }
        runCatching { businessesReading(rate, src, now) }.onFailure { log.error("No se pudo poner la tasa en los negocios", it) }
        return true
    }

    private fun applyPanel(read: Long, now: Long) {
        control.setSetting("cobro.tasa", TasaDolar.final(read, margin()).toString())
        control.setSetting(K_BASE, read.toString())
        control.setSetting(K_AT, now.toString())
        control.setSetting(K_PENDING, "")
    }

    /** Una lectura nueva en el panel: menos de 5 % se pone sola; 5 % o más espera respuesta (aviso en Inicio y por correo). */
    private fun panelReading(read: Long, src: String, now: Long) {
        if (!auto() || src != source()) return
        val base = long(K_BASE)
        when (TasaDolar.decide(base, read)) {
            TasaDolar.Decision.APPLY -> applyPanel(read, now)
            TasaDolar.Decision.ASK -> if (long(K_PENDING) != read) {
                control.setSetting(K_PENDING, read.toString())
                val pct = TasaDolar.changePct(base, read)
                notifyAdmin("La tasa del dólar ${TasaDolar.moved(pct)} ${TasaDolar.pctText(pct)} %",
                    "${TasaDolar.sourceShort(src)}: ${TasaDolar.rateText(base)} → ${TasaDolar.rateText(read)}. No se puso sola: el cliente sigue viendo RD$ ${TasaDolar.rateText(long("cobro.tasa"))}.\n\n" +
                        "Entra al panel → Cobros → Ajustes y elige \"Usar ${TasaDolar.rateText(TasaDolar.final(read, margin()))}\" (con tu margen de ${margin()} %) o \"Seguir con ${TasaDolar.rateText(long("cobro.tasa"))}\".")
            }
        }
    }

    private fun notifyAdmin(subject: String, text: String) {
        val to = control.setting(Monitor.EMAIL_KEY)?.takeIf { it.isNotBlank() } ?: return
        runCatching { s.mail.send(to, "Vitrina POS · $subject", text) }.onFailure { log.warn("No salió el aviso de la tasa: {}", it.toString()) }
    }

    /**
     * Guardar Cobros → Ajustes: "Actualizarla sola cada día", "De dónde" y "Margen" (null = no cambia: un panel de antes no
     * los manda). Al encenderla o cambiar de fuente se pone la última lectura; al cambiar el margen, se recalcula.
     */
    fun savePanel(on: Boolean?, src: String?, margin: Int?, now: Long = clock()) {
        if (on == null && src == null && margin == null) return
        val wasOn = auto(); val oldSrc = source(); val oldMargin = margin()
        on?.let { control.setSetting(K_AUTO, if (it) "1" else "0") }
        src?.takeIf { it in TasaDolar.sources }?.let { control.setSetting(K_SOURCE, it) }
        margin?.let { control.setSetting(K_MARGIN, it.coerceIn(0, TasaDolar.MARGIN_MAX).toString()) }
        if (!auto()) { control.setSetting(K_PENDING, ""); return }
        val source = source()
        if (!wasOn || source != oldSrc) {
            val latest = control.dollarRates(source, 1).firstOrNull()
            if (latest != null) applyPanel(latest.rate, now) else { control.setSetting(K_BASE, "0"); control.setSetting(K_PENDING, "") }
            // Sin la lectura de hoy de esa fuente: se lee ya, en otro hilo (nunca dentro del pedido).
            if (todayReading(source, now) == null) s.background.run("tasa-dolar") { runCatching { readNow(source) } }
        } else if (margin() != oldMargin && long(K_BASE) > 0) {
            control.setSetting("cobro.tasa", TasaDolar.final(long(K_BASE), margin()).toString())
        }
    }

    /** "Usar X" ([use]) o "Seguir con Y" en el aviso amarillo del panel. */
    fun decidePanel(use: Boolean, now: Long = clock()) {
        val p = long(K_PENDING)
        if (p <= 0) return
        if (use) applyPanel(p, now) else control.setSetting(K_PENDING, "")
    }

    fun admin(now: Long = clock()): TasaAdmin {
        val src = source(); val m = margin()
        val read = control.dollarRates(src, 5)
        val base = long(K_BASE); val pend = long(K_PENDING)
        val on = auto()
        val today = day(now)
        val failed = on && read.firstOrNull()?.day != today && long(K_FAILED).let { it > 0 && day(it) == today }
        return TasaAdmin(on, src, TasaDolar.sourceName(src), m, long("cobro.tasa"), base, long(K_AT),
            pend.takeIf { on } ?: 0, if (on && pend > 0) TasaDolar.changePct(base, pend) else 0.0, if (on && pend > 0) TasaDolar.final(pend, m) else 0,
            failed, failed && hour(now) < TasaDolar.LAST_HOUR, read.firstOrNull()?.rate ?: 0, read.firstOrNull()?.at ?: 0,
            read.reversed().map { TasaDia(if (it.day == today) "hoy" else WEEKDAY[it.day.dayOfWeek.value - 1], it.rate) })
    }

    /** La lectura más nueva (la que usan los negocios con "Sola cada día"). */
    fun latest(): DollarRateInfo = control.dollarRates(source(), 1).firstOrNull()?.let { DollarRateInfo(it.rate, it.source, it.at) } ?: DollarRateInfo(source = source())

    // ---------- Los negocios con "Sola cada día" ----------
    // Se anotan en la base central (como las membresías que se cobran solas) para no abrir todas las bases cada día.

    private fun registry(): Set<Long> = control.setting(K_BUSINESSES).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
    private fun register(id: Long, on: Boolean) = synchronized(this) {
        val ids = registry()
        val next = if (on) ids + id else ids - id
        if (next != ids) control.setSetting(K_BUSINESSES, next.sorted().joinToString(","))
    }
    fun registered(): Set<Long> = registry()

    private fun values(repo: Repository): Map<String, String> =
        repo.db.settingQueries.selectAll().executeAsList().filter { it.key == TasaDolar.AUTO_KEY || it.key == TasaDolar.CLOUD_KEY }.associate { it.key to it.content }

    private fun businessesReading(read: Long, src: String, now: Long) {
        var n = 0
        for (id in registry()) runCatching {
            if (!s.tenants.exists(id)) { register(id, false); return@runCatching }
            val keep = s.tenants.use(id) { repo -> synchronized(repo) { businessReading(repo, read, src, now) } }
            if (!keep) register(id, false) else n++
        }.onFailure { log.error("No se pudo poner la tasa del dólar en el negocio {}", id, it) }
        if (n > 0) log.info("Tasa del dólar puesta en {} negocios", n)
    }

    /**
     * Una lectura nueva en un negocio con "Sola cada día": menos de 5 % contra la última aplicada se pone sola (en su
     * payPaypalRate, como si la hubiera escrito); 5 % o más queda esperando su respuesta. false = ya no la tiene sola.
     */
    fun businessReading(repo: Repository, read: Long, src: String, now: Long = clock()): Boolean {
        val v = values(repo)
        val a = TasaDolar.auto(v)
        if (!a.on) return false
        val c = TasaDolar.cloud(v)
        val out = LinkedHashMap<String, String>()
        when (TasaDolar.decide(c.base, read)) {
            TasaDolar.Decision.APPLY -> {
                val rate = TasaDolar.final(read, a.margin)
                if (rate != repo.currentSettings().payPaypalRate) out["payPaypalRate"] = rate.toString()
                out[TasaDolar.CLOUD_KEY] = TasaDolar.encodeCloud(TasaDolar.Cloud(read, src, now))
            }
            TasaDolar.Decision.ASK -> if (c.pend != read) out[TasaDolar.CLOUD_KEY] = TasaDolar.encodeCloud(c.copy(pend = read, pendAt = now))
        }
        if (out.isNotEmpty()) repo.applyLocal(Op.SaveSettings(out), WHO, "Nube")
        return true
    }

    /**
     * El negocio cambió "Sola cada día" o su margen (llegó su operación): se anota o se quita de la lista y, si está sola,
     * su tasa se pone ya con la lectura que tenía (al cambiar el margen) o con la más nueva (al encenderla sin lectura).
     */
    fun businessChanged(business: Long, repo: Repository, now: Long = clock()) {
        val v = values(repo)
        val a = TasaDolar.auto(v)
        register(business, a.on)
        if (!a.on) return
        val c = TasaDolar.cloud(v)
        val latest = control.dollarRates(source(), 1).firstOrNull()
        val base = c.base.takeIf { it > 0 } ?: latest?.rate ?: return
        val out = LinkedHashMap<String, String>()
        val rate = TasaDolar.final(base, a.margin)
        if (rate != repo.currentSettings().payPaypalRate) out["payPaypalRate"] = rate.toString()
        if (c.base != base && latest != null) out[TasaDolar.CLOUD_KEY] = TasaDolar.encodeCloud(TasaDolar.Cloud(base, latest.source, latest.at))
        if (out.isNotEmpty()) repo.applyLocal(Op.SaveSettings(out), WHO, "Nube")
    }

    companion object {
        const val K_AUTO = "cobro.tasa.auto"
        const val K_SOURCE = "cobro.tasa.fuente"
        const val K_MARGIN = "cobro.tasa.margen"
        const val K_BASE = "cobro.tasa.base"
        const val K_AT = "cobro.tasa.aplicada"
        const val K_PENDING = "cobro.tasa.pendiente"
        const val K_TRIED = "tasa.intento"
        const val K_FAILED = "tasa.fallo"
        const val K_BUSINESSES = "tasa.negocios"
        /** Quien aparece en la actividad del negocio cuando la nube pone la tasa. */
        const val WHO = "Tasa del dólar (sola)"
        val WEEKDAY = listOf("lun", "mar", "mié", "jue", "vie", "sáb", "dom")
    }
}
