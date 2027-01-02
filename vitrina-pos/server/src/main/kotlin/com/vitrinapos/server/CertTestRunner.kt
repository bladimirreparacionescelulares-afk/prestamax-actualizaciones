package com.vitrinapos.server

import com.vitrinapos.data.CertTestCase
import com.vitrinapos.data.CertTestSet
import com.vitrinapos.data.CertTests
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Sheets
import com.vitrinapos.fiscal.DgiiClient
import com.vitrinapos.fiscal.DgiiEnv
import com.vitrinapos.fiscal.DgiiStatus
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.TaxId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import org.w3c.dom.Element
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Estructura de un documento de la DGII sacada de su XSD: para cada columna del Excel del set de pruebas
 * ("NombreItem[3]", "TipoCodigo[2][1]"), dónde va en el XML y en qué orden.
 */
object XsdLayouts {
    class Seg(val name: String, val repeats: Boolean, val key: String)
    class Spec(val segs: List<Seg>) { val indexes get() = segs.count { it.repeats } }
    class Layout(val root: String, val byColumn: Map<String, Spec>, val order: Map<String, Int>, val required: List<String> = emptyList())

    /** Columnas del Excel con otro nombre que el del XSD (el número de línea de un descuento o recargo global). */
    private val aliases = mapOf("DescuentosORecargos/DescuentoORecargo/NumeroLinea" to "numerolineador")

    private val cache = ConcurrentHashMap<String, Layout>()
    fun get(schema: String): Layout = cache.getOrPut(schema) { build(schema) }

    private const val XS = "http://www.w3.org/2001/XMLSchema"

    private fun build(schema: String): Layout {
        val res = XsdLayouts::class.java.getResourceAsStream("/dgii-xsd/$schema.xsd") ?: error("Falta el esquema $schema")
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(res)
        val rootEl = children(doc.documentElement).first { it.localName == "element" }
        val byColumn = HashMap<String, Spec>()
        val order = HashMap<String, Int>()
        val required = ArrayList<String>()
        var pos = 0
        fun walk(el: Element, parentKey: String, segs: List<Seg>) {
            for (child in elementsOf(el)) {
                val name = child.getAttribute("name")
                val key = if (parentKey.isEmpty()) name else "$parentKey/$name"
                val seg = Seg(name, child.getAttribute("maxOccurs").let { it.isNotEmpty() && it != "1" }, key)
                if (isComplex(child)) {
                    order.putIfAbsent(key, pos)
                    // Obligatorio y sin repetirse: va aunque el Excel no traiga ninguno de sus datos (Comprador del E32).
                    if (child.getAttribute("minOccurs") != "0" && !seg.repeats && segs.none { it.repeats }) required += key
                    walk(child, key, segs + seg)
                } else {
                    order[key] = pos++
                    val spec = Spec(segs + seg)
                    val col = (aliases[key] ?: name.lowercase()) + "#" + spec.indexes
                    byColumn.putIfAbsent(col, spec)
                }
            }
        }
        walk(rootEl, "", emptyList())
        return Layout(rootEl.getAttribute("name"), byColumn, order, required)
    }

    private fun children(e: Element): List<Element> {
        val out = ArrayList<Element>()
        var n = e.firstChild
        while (n != null) { if (n is Element) out += n; n = n.nextSibling }
        return out
    }

    private fun isComplex(e: Element) = children(e).any { it.localName == "complexType" && children(it).any { c -> c.localName in setOf("sequence", "choice", "all") } }

    /** Los xs:element hijos de un elemento complejo, en orden (atravesando sequence/choice/all). */
    private fun elementsOf(e: Element): List<Element> {
        val ct = children(e).firstOrNull { it.localName == "complexType" } ?: return emptyList()
        val out = ArrayList<Element>()
        fun scan(x: Element) {
            for (c in children(x)) when (c.localName) {
                "sequence", "choice", "all" -> scan(c)
                "element" -> if (c.namespaceURI == XS && c.getAttribute("name").isNotEmpty()) out += c
            }
        }
        scan(ct)
        return out
    }

    // ---------------- Armado ----------------

    private class Node(val name: String, val key: String, val index: Int) {
        val children = ArrayList<Node>()
        var text: String? = null
    }

    private val columnRe = Regex("^([^\\[\\]]+)((?:\\[\\d+])*)$")
    private val ignored = setOf("casoprueba")

    fun isEmptyCell(v: String?) = v == null || v.isBlank() || v.trim().equals("#e", true)

    /** Arma el XML (sin firmar) con las columnas y valores. Lanza un error con las columnas que no reconoce. */
    fun xml(schema: String, fields: List<List<String>>): String {
        val l = get(schema)
        val root = Node(l.root, "", 0)
        val unknown = ArrayList<String>()
        for (f in fields) {
            val column = f.getOrNull(0)?.trim() ?: continue
            val value = f.getOrNull(1)
            if (isEmptyCell(value)) continue
            val m = columnRe.find(column) ?: run { unknown += column; null } ?: continue
            val base = m.groupValues[1].trim().lowercase()
            if (base in ignored) continue
            val idx = Regex("\\[(\\d+)]").findAll(m.groupValues[2]).map { it.groupValues[1].toInt() }.toList()
            val spec = l.byColumn["$base#${idx.size}"] ?: run { unknown += column; null } ?: continue
            var node = root
            var i = 0
            spec.segs.forEachIndexed { si, seg ->
                val index = if (seg.repeats) idx[i++] else 0
                val leaf = si == spec.segs.lastIndex
                val found = if (leaf) null else node.children.firstOrNull { it.key == seg.key && it.index == index }
                node = found ?: Node(seg.name, seg.key, index).also { node.children += it }
            }
            node.text = value(spec.segs.last().name, value!!.trim())
        }
        for (key in l.required) {
            var node = root
            var ok = true
            val parts = key.split('/')
            parts.forEachIndexed { i, name ->
                if (!ok) return@forEachIndexed
                val k = parts.take(i + 1).joinToString("/")
                val found = node.children.firstOrNull { it.key == k }
                node = when {
                    found != null -> found
                    i == parts.lastIndex -> Node(name, k, 0).also { node.children += it }
                    else -> { ok = false; node }
                }
            }
        }
        if (unknown.isNotEmpty()) throw IllegalArgumentException("Columnas que no van en el ${l.root}: ${unknown.take(6).joinToString(", ")}")
        val sb = StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        fun write(n: Node) {
            sb.append('<').append(n.name).append('>')
            val t = n.text
            if (t != null) for (c in t) when (c) { '&' -> sb.append("&amp;"); '<' -> sb.append("&lt;"); '>' -> sb.append("&gt;"); else -> sb.append(c) }
            else n.children.sortedWith(compareBy({ l.order[it.key] ?: Int.MAX_VALUE }, { it.index })).forEach { write(it) }
            sb.append("</").append(n.name).append('>')
        }
        write(root)
        return sb.toString()
    }

    /** Una fecha que Excel guardó como número (días desde 1899-12-30) se escribe como la pide la DGII. */
    private fun value(name: String, v: String): String {
        if (!name.startsWith("Fecha")) return v
        val d = v.toDoubleOrNull() ?: return v
        if (d < 20_000 || d > 80_000) return v
        val base = java.time.LocalDateTime.of(1899, 12, 30, 0, 0).plusSeconds(Math.round(d * 86_400))
        return if (name.startsWith("FechaHora")) base.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm:ss"))
        else base.format(java.time.format.DateTimeFormatter.ofPattern("dd-MM-yyyy"))
    }
}

/** El set de pruebas de la DGII: se carga el Excel, se arma cada caso, se firma y se envía al ambiente de Certificación. */
class CertTestRunner(private val tenants: Tenants) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    /** Para las pruebas: otro transporte en lugar de la DGII. */
    var http: DgiiClient.Http = DgiiClient.Http.Default
    /** Esperas entre consultas de estado (en las pruebas, cero). */
    var pollDelays = listOf(3_000L, 5_000L, 10_000L, 15_000L, 30_000L, 60_000L)

    private fun key(kind: String) = "cert.tests.$kind"

    fun state(biz: Long, kind: String): CertTestSet? {
        val raw = tenants.repo(biz).metaGet(key(kind))?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { json.decodeFromString(CertTestSet.serializer(), raw) }.getOrNull()
            ?.let { it.copy(running = "$biz:$kind" in running) }
    }

    private fun save(repo: Repository, set: CertTestSet) = repo.metaPut(key(set.kind), json.encodeToString(CertTestSet.serializer(), set.copy(running = false)))

    // ---------------- Cargar el archivo ----------------

    /** Lee el Excel (o un CSV de una hoja), reconoce qué set es y revisa cada caso con los esquemas. */
    fun load(biz: Long, fileName: String, bytes: ByteArray, now: Long = System.currentTimeMillis()): CertTestSet {
        val repo = tenants.repo(biz)
        val rnc = TaxId.digits(repo.settings.value.fiscalRnc)
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        val sheets = if (isZip) Sheets.readXlsxSheets(bytes) else listOf(fileName to Sheets.read(fileName, bytes))
        fun header(rows: List<List<String>>) = rows.firstOrNull().orEmpty().map { it.trim().lowercase() }
        val ecf = sheets.firstOrNull { it.first.trim().equals("ECF", true) } ?: sheets.firstOrNull { h -> header(h.second).let { "tipoecf" in it && ("encf" in it) } }
        val rfce = sheets.firstOrNull { it.first.trim().equals("RFCE", true) } ?: sheets.firstOrNull { h -> header(h.second).let { "codigoseguridadecf" in it } }
        val acecf = sheets.firstOrNull { h -> header(h.second).let { "estado" in it && "rnccomprador" in it && "tipoecf" !in it } }
        val set = when {
            ecf != null -> loadEcf(ecf.second, rfce?.second, fileName, rnc, now)
            acecf != null -> loadAcecf(acecf.second, fileName, rnc, now)
            else -> throw IllegalArgumentException("El archivo no parece un set de pruebas de la DGII (no tiene las columnas TipoeCF y ENCF, ni las de aprobación comercial).")
        }
        if (set.cases.isEmpty()) throw IllegalArgumentException("El archivo no trae casos.")
        val other = set.rnc.takeIf { it.isNotBlank() && rnc.isNotBlank() && it != rnc }
        if (other != null) throw IllegalArgumentException("Este set es del RNC ${TaxId.format(other)}, no del de tu negocio (${TaxId.format(rnc)}).")
        if ("${biz}:${set.kind}" in running) throw IllegalStateException("Hay un envío en curso: espera a que termine.")
        save(repo, set)
        return set
    }

    private fun rowsOf(rows: List<List<String>>): List<List<List<String>>> {
        val head = rows.firstOrNull().orEmpty().map { it.trim() }
        return rows.drop(1).filter { r -> r.any { !XsdLayouts.isEmptyCell(it) } }.map { r ->
            head.indices.mapNotNull { i -> val v = r.getOrNull(i); if (XsdLayouts.isEmptyCell(v) || head[i].isEmpty()) null else listOf(head[i], v!!.trim()) }
        }
    }

    private fun get(f: List<List<String>>, name: String) = f.firstOrNull { it[0].equals(name, true) }?.get(1)

    private fun loadEcf(ecf: List<List<String>>, rfce: List<List<String>>?, fileName: String, rnc: String, now: Long): CertTestSet {
        val rfceRows = rfce?.let { rowsOf(it) }.orEmpty()
        val cases = rowsOf(ecf).mapIndexedNotNull { i, f ->
            val encf = (get(f, "ENCF") ?: get(f, "eNCF"))?.uppercase() ?: return@mapIndexedNotNull null
            val type = get(f, "TipoeCF")?.toDoubleOrNull()?.toInt() ?: return@mapIndexedNotNull null
            val base = CertTestCase(i + 1, type, encf, get(f, "MontoTotal") ?: "0", f)
            val c = if (base.viaRfce) base.copy(rfce = rfceRows.firstOrNull { r -> (get(r, "ENCF") ?: get(r, "eNCF"))?.uppercase() == encf }) else base
            check(c, now)
        }
        val issuer = cases.firstNotNullOfOrNull { get(it.fields, "RNCEmisor") }.orEmpty()
        return CertTestSet(CertTests.ECF, fileName, now, TaxId.digits(issuer), cases)
    }

    private fun loadAcecf(rows: List<List<String>>, fileName: String, rnc: String, now: Long): CertTestSet {
        val cases = rowsOf(rows).mapIndexedNotNull { i, f ->
            val encf = (get(f, "eNCF") ?: get(f, "ENCF"))?.uppercase() ?: return@mapIndexedNotNull null
            val type = encf.drop(1).take(2).toIntOrNull() ?: 0
            check(CertTestCase(i + 1, type, encf, get(f, "MontoTotal") ?: "0", f, status = CertTests.PENDING), now, acecf = true)
        }
        // En la aprobación comercial el negocio es el comprador.
        val buyer = cases.firstNotNullOfOrNull { get(it.fields, "RNCComprador") }.orEmpty()
        return CertTestSet(CertTests.ACECF, fileName, now, TaxId.digits(buyer), cases)
    }

    /** Revisa el caso con el esquema antes de enviarlo: un rechazo de la DGII reinicia el set. */
    private fun check(c: CertTestCase, now: Long, acecf: Boolean = false): CertTestCase = runCatching {
        if (acecf) DgiiSchemas.validate(acecfXml(c, now))?.let { return c.copy(status = CertTests.ERROR, message = it) }
        else {
            DgiiSchemas.validate(ecfXml(c, now))?.let { return c.copy(status = CertTests.ERROR, message = it) }
            if (c.viaRfce) DgiiSchemas.validate(rfceXml(c, "AAAAAA"))?.let { return c.copy(status = CertTests.ERROR, message = "Resumen: $it") }
        }
        c
    }.getOrElse { c.copy(status = CertTests.ERROR, message = it.message ?: "No se pudo armar") }

    private fun ecfXml(c: CertTestCase, signedAt: Long) =
        XsdLayouts.xml("ecf${c.type}", c.fields.filterNot { it[0].equals("FechaHoraFirma", true) } + listOf(listOf("FechaHoraFirma", Ecf.stamp(signedAt))))

    private fun rfceXml(c: CertTestCase, securityCode: String): String {
        val layout = XsdLayouts.get("rfce")
        val src = c.rfce ?: c.fields.filter { f ->
            val m = Regex("^([^\\[\\]]+)((?:\\[\\d+])*)$").find(f[0].trim()) ?: return@filter false
            layout.byColumn.containsKey(m.groupValues[1].trim().lowercase() + "#" + Regex("\\[").findAll(m.groupValues[2]).count())
        }
        return XsdLayouts.xml("rfce", src.filterNot { it[0].equals("CodigoSeguridadeCF", true) } + listOf(listOf("CodigoSeguridadeCF", securityCode)))
    }

    private fun acecfXml(c: CertTestCase, now: Long): String {
        val f = if (c.fields.any { it[0].equals("FechaHoraAprobacionComercial", true) }) c.fields else c.fields + listOf(listOf("FechaHoraAprobacionComercial", Ecf.stamp(now)))
        return XsdLayouts.xml("acecf", f)
    }

    // ---------------- Enviar ----------------

    /**
     * Envía en segundo plano. [mode]: "pendientes" (sin enviar, rechazados y por corregir), "todo" (otra vez desde cero)
     * o "consultar" (solo pregunta el estado de los que están en proceso).
     */
    fun start(biz: Long, kind: String, mode: String): CertTestSet {
        val repo = tenants.repo(biz)
        val set = state(biz, kind) ?: throw IllegalArgumentException("Primero sube el Excel del portal de la DGII.")
        if (mode != "consultar" && repo.fiscal.cloudCert == null) throw IllegalStateException("Sube primero el certificado digital a la nube.")
        val tag = "$biz:$kind"
        if (!running.add(tag)) return set.copy(running = true)
        scope.launch {
            try { run(repo, set, mode) } finally { running.remove(tag) }
        }
        return set.copy(running = true)
    }

    private suspend fun run(repo: Repository, start: CertTestSet, mode: String) {
        var set = start
        val client = DgiiClient(DgiiEnv.CERT, { xml -> repo.fiscal.sign(xml).xml }, http)
        // Firma: el XML firmado y el código de seguridad (los 6 primeros caracteres de la firma).
        val sign: (String) -> Pair<String, String> = { xml -> repo.fiscal.sign(xml).let { it.xml to it.securityCode } }
        fun update(c: CertTestCase) { set = set.copy(cases = set.cases.map { if (it.n == c.n) c else it }); save(repo, set) }
        val retry = setOf(CertTests.PENDING, CertTests.REJECTED, CertTests.ERROR)
        val todo = when (mode) {
            "todo" -> set.cases
            "consultar" -> emptyList()
            else -> set.cases.filter { it.status in retry }
        }
        if (set.kind == CertTests.ACECF) {
            todo.forEach { update(sendApproval(client, sign, it)) }
            return
        }
        // Primero los comprobantes; las notas de débito y crédito después, cuando ya están aceptados los que modifican.
        val (notes, docs) = todo.partition { it.type == 33 || it.type == 34 }
        docs.forEach { update(sendEcf(client, sign, it)) }
        poll(client, { set }, ::update)
        notes.forEach { update(sendEcf(client, sign, it)) }
        poll(client, { set }, ::update)
    }

    private fun sendEcf(client: DgiiClient, sign: (String) -> Pair<String, String>, c0: CertTestCase): CertTestCase {
        val c = c0.copy(status = CertTests.PENDING, message = "", trackId = "")
        val now = System.currentTimeMillis()
        return try {
            val xml = ecfXml(c, now)
            DgiiSchemas.validate(xml)?.let { return c.copy(status = CertTests.ERROR, message = it) }
            val signed = sign(xml)
            val file = "${TaxId.digits(get(c.fields, "RNCEmisor").orEmpty())}${c.encf}.xml"
            if (c.viaRfce) {
                val rx = rfceXml(c, signed.second)
                DgiiSchemas.validate(rx)?.let { return c.copy(status = CertTests.ERROR, message = "Resumen: $it") }
                val r = client.sendRfce(file, sign(rx).first)
                c.copy(status = map(r.status), message = r.message, securityCode = signed.second, signedE32 = signed.first, sentAt = now)
            } else {
                val r = client.sendEcf(file, signed.first)
                c.copy(status = CertTests.SENT, trackId = r.trackId, message = r.message, securityCode = signed.second, sentAt = now)
            }
        } catch (e: Exception) {
            c.copy(status = CertTests.ERROR, message = e.message ?: "No se pudo enviar")
        }
    }

    private fun sendApproval(client: DgiiClient, sign: (String) -> Pair<String, String>, c: CertTestCase): CertTestCase = try {
        val now = System.currentTimeMillis()
        val xml = acecfXml(c, now)
        DgiiSchemas.validate(xml)?.let { return c.copy(status = CertTests.ERROR, message = it) }
        val file = "${TaxId.digits(get(c.fields, "RNCComprador").orEmpty())}${c.encf}.xml"
        val r = client.sendApproval(file, sign(xml).first)
        c.copy(status = CertTests.ACCEPTED, message = r.message, sentAt = now)
    } catch (e: Exception) {
        c.copy(status = CertTests.ERROR, message = e.message ?: "No se pudo enviar")
    }

    /** Pregunta el estado de los que están en proceso, cada vez más espaciado. */
    private suspend fun poll(client: DgiiClient, current: () -> CertTestSet, update: (CertTestCase) -> Unit) {
        for (wait in listOf(0L) + pollDelays) {
            val open = current().cases.filter { it.status == CertTests.SENT && it.trackId.isNotBlank() }
            if (open.isEmpty()) return
            if (wait > 0) delay(wait)
            open.forEach { c ->
                runCatching { client.status(c.trackId) }.onSuccess { r ->
                    update(c.copy(status = map(r.status), message = r.message.ifBlank { c.message }))
                }
            }
        }
    }

    private fun map(s: DgiiStatus) = when (s) {
        DgiiStatus.ACCEPTED -> CertTests.ACCEPTED
        DgiiStatus.CONDITIONAL -> CertTests.CONDITIONAL
        DgiiStatus.REJECTED -> CertTests.REJECTED
        else -> CertTests.SENT
    }

    /** Los E32 menores de RD$250 mil firmados (se suben en el portal), como ZIP. */
    fun signedE32Zip(biz: Long): ByteArray? {
        val set = state(biz, CertTests.ECF) ?: return null
        val files = set.cases.filter { it.signedE32.isNotBlank() }
        if (files.isEmpty()) return null
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            files.forEach { c ->
                z.putNextEntry(java.util.zip.ZipEntry("${set.rnc}${c.encf}.xml"))
                z.write(c.signedE32.toByteArray(Charsets.UTF_8))
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
