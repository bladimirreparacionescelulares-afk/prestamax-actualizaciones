package com.vitrinapos.server

import com.vitrinapos.net.ErrorBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/**
 * La Guía de uso de Vitrina POS (/guia), para los dueños y cajeros. El texto está en resources/guia: un índice
 * (indice.txt, con el número, el color y el título de cada parte) y un archivo Markdown sencillo por sección; las
 * capturas, en guia/capturas. Cómo escribir una sección: resources/guia/README.md.
 * Se ve en cualquier dominio del servidor (como /sitio); /guia/imprimir es la versión para guardar en PDF.
 */
object Guia {
    class Parte(val n: Int, val color: String, val title: String, val about: String, val sections: List<Seccion>) {
        val soon get() = sections.isEmpty()
        val soft get() = mix(color, 0.10)
    }

    /** Una sección ya convertida: [num] = "2.1" (también es su ancla: /guia#2.1). */
    class Seccion(val num: String, val title: String, val file: String, val body: String, val shots: List<String>, val missing: List<String>)

    class Indice(val date: String, val parts: List<Parte>)

    private fun res(path: String) = Guia::class.java.getResource("/guia/$path")

    /** Se lee una vez (los archivos van dentro del programa). */
    val indice: Indice by lazy { load() }

    fun load(read: (String) -> String? = { res(it)?.readText(Charsets.UTF_8) }, hasShot: (String) -> String? = ::shotFile): Indice {
        val lines = read("indice.txt")?.lines() ?: error("Falta guia/indice.txt")
        var date = ""
        val parts = mutableListOf<Pair<List<String>, MutableList<String>>>()
        for (raw in lines) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#")) continue
            when {
                l.startsWith("fecha") && l.contains('=') -> date = l.substringAfter('=').trim()
                l.startsWith("-") -> parts.lastOrNull()?.second?.add(l.removePrefix("-").trim())
                l.contains('|') -> parts += l.split('|').map { it.trim() } to mutableListOf()
            }
        }
        return Indice(date, parts.map { (cols, files) ->
            Parte(cols[0].toInt(), cols.getOrElse(1) { "#5f6b68" }, cols.getOrElse(2) { "" }, cols.getOrElse(3) { "" },
                files.map { f -> parse(f, read(f) ?: "# ${cols[0]}.? (falta el archivo $f)", hasShot) })
        })
    }

    // ---------- Markdown sencillo → HTML ----------

    private val STEP = Regex("^(\\d+)\\.\\s+(.*)$")
    private val IMG = Regex("!\\[([^\\]]*)]\\(([a-z0-9-]+)\\)")
    private val HEAD = Regex("^#\\s+(\\d+\\.\\d+)\\s+(.*)$")

    fun parse(file: String, text: String, hasShot: (String) -> String? = ::shotFile): Seccion {
        val src = text.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "").replace("\r", "")
        val lines = src.lines()
        var num = ""
        var title = file
        val out = StringBuilder()
        val shots = mutableListOf<String>()
        val missing = mutableListOf<String>()
        val para = mutableListOf<String>()
        val list = mutableListOf<String>()
        var inSteps = false
        fun flushPara() { if (para.isNotEmpty()) { out.append("<p>").append(inline(para.joinToString(" "))).append("</p>\n"); para.clear() } }
        fun flushList() { if (list.isNotEmpty()) { out.append("<ul>").append(list.joinToString("") { "<li>${inline(it)}</li>" }).append("</ul>\n"); list.clear() } }
        fun closeSteps() { if (inSteps) { out.append("</ol>\n"); inSteps = false } }
        fun flushAll() { flushPara(); flushList() }
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val l = raw.trim()
            when {
                l.isEmpty() -> flushAll()
                HEAD.matches(l) && num.isEmpty() -> { val m = HEAD.find(l)!!; num = m.groupValues[1]; title = m.groupValues[2].trim() }
                l.startsWith("## ") -> { flushAll(); closeSteps(); out.append("<h3>").append(inline(l.removePrefix("## "))).append("</h3>\n") }
                l.startsWith(">") -> {
                    flushAll(); closeSteps()
                    val box = mutableListOf(l.removePrefix(">").trim())
                    // Las líneas ">" seguidas son el mismo recuadro, salvo que empiecen con otra palabra (Consejo:, Cuidado:…).
                    while (i + 1 < lines.size && lines[i + 1].trim().startsWith(">") && kindOf(lines[i + 1].trim().removePrefix(">").trim()) == null) {
                        i++; box += lines[i].trim().removePrefix(">").trim()
                    }
                    out.append(callout(box.joinToString(" ")))
                }
                STEP.matches(l) && !raw.startsWith(" ") -> {
                    flushAll()
                    val m = STEP.find(l)!!
                    val detail = mutableListOf<String>()
                    while (i + 1 < lines.size && lines[i + 1].startsWith("  ") && lines[i + 1].isNotBlank()) { i++; detail += lines[i].trim() }
                    if (!inSteps) { out.append("<ol class=\"pasos\">\n"); inSteps = true }
                    out.append("<li class=\"paso\"><span class=\"n\">${m.groupValues[1]}</span><div><b>")
                        .append(inline(m.groupValues[2].trim().removeSurrounding("**")))
                        .append("</b>")
                    if (detail.isNotEmpty()) out.append("<span>").append(inline(detail.joinToString(" "))).append("</span>")
                    out.append("</div></li>\n")
                }
                l.startsWith("![") && l.replace(IMG, "").isBlank() -> {
                    flushAll(); closeSteps()
                    val imgs = IMG.findAll(l).toList()
                    out.append(if (imgs.size > 1) "<div class=\"shots\">" else "")
                    imgs.forEach { m ->
                        val alt = m.groupValues[1]; val name = m.groupValues[2]
                        shots += name
                        val f = hasShot(name)
                        if (f == null) missing += name
                        out.append(figure(name, alt, f))
                    }
                    out.append(if (imgs.size > 1) "</div>\n" else "")
                }
                l.startsWith("- ") || l.startsWith("* ") -> { flushPara(); closeSteps(); list += l.drop(2) }
                (raw.startsWith("  ") && list.isNotEmpty()) -> list[list.lastIndex] = list.last() + " " + l
                else -> { flushList(); closeSteps(); para += l }
            }
            i++
        }
        flushAll(); closeSteps()
        return Seccion(num.ifEmpty { file.substringBefore('-') }, title, file, out.toString(), shots, missing)
    }

    private val KINDS = listOf("Antes" to ("antes" to "✅"), "Consejo" to ("consejo" to "💡"), "Cuidado" to ("cuidado" to "⚠️"))
    private fun kindOf(text: String) = KINDS.firstOrNull { text.startsWith(it.first + ":", ignoreCase = true) }

    private fun callout(text: String): String {
        val k = kindOf(text)
        val body = if (k != null) text.substring(k.first.length + 1).trim() else text
        val (cls, icon) = k?.second ?: ("nota" to "ℹ️")
        val label = k?.first?.let { "<b>$it:</b> " } ?: ""
        return "<div class=\"caja $cls\"><span class=\"ic\" aria-hidden=\"true\">$icon</span><div>$label${inline(body)}</div></div>\n"
    }

    /** La captura (o, si todavía no existe, un recuadro discreto que lo dice). */
    private fun figure(name: String, alt: String, file: String?): String {
        val kind = if (name.endsWith("-celular")) "celular" else "pc"
        if (file == null) return "<figure class=\"shot $kind falta\" data-captura=\"$name\"><div>Captura pendiente: ${esc(alt.ifBlank { name })}</div></figure>"
        val ver = com.vitrinapos.AppInfo.VERSION
        return "<figure class=\"shot $kind\"><img src=\"/guia/a/$file?v=$ver\" alt=\"${esc(alt)}\" loading=\"lazy\">" +
            (if (alt.isNotBlank()) "<figcaption>${esc(alt)}</figcaption>" else "") + "</figure>"
    }

    /** El archivo de una captura dentro de guia/capturas (webp, png o jpg), o null si falta. */
    fun shotFile(name: String): String? = listOf("webp", "png", "jpg").map { "$name.$it" }.firstOrNull { res("capturas/$it") != null }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** **negrita**, `tecla` y [texto](#2.1) o [texto](https://…). Todo lo demás se escapa. */
    fun inline(s: String): String {
        var t = esc(s)
        t = Regex("\\*\\*(.+?)\\*\\*").replace(t) { "<b>${it.groupValues[1]}</b>" }
        t = Regex("`([^`]+)`").replace(t) { "<kbd>${it.groupValues[1]}</kbd>" }
        t = Regex("\\[([^\\]]+)]\\((#[0-9a-z.-]+|https?://[^)\\s\"]+)\\)").replace(t) { "<a href=\"${it.groupValues[2]}\">${it.groupValues[1]}</a>" }
        return t
    }

    /** #0e7c66 mezclado con blanco (fondo suave de la parte). */
    fun mix(hex: String, k: Double): String {
        val c = hex.removePrefix("#").takeIf { it.length == 6 }?.toLongOrNull(16) ?: return "#f1f4f3"
        fun ch(shift: Int) = (((c shr shift) and 0xFF) * k + 255 * (1 - k)).toInt().coerceIn(0, 255)
        return "#%02x%02x%02x".format(ch(16), ch(8), ch(0))
    }

    private val COLOR = Regex("#[0-9a-fA-F]{6}")

    // ---------- La página ----------

    /** La guía completa. [print] = la versión para imprimir o guardar en PDF (A4). */
    fun page(print: Boolean, idx: Indice = indice): String {
        val ver = com.vitrinapos.AppInfo.VERSION
        val parts = idx.parts
        fun c(p: Parte) = p.color.takeIf { COLOR.matches(it) } ?: "#5f6b68"
        // Al imprimir, cada parte con su franja de color arriba de cada hoja ("5 · BÁSCULA Y VENTA POR PESO").
        val pageRules = parts.filter { !it.soon }.joinToString("\n") { p ->
            val line = "border-bottom:1.6mm solid ${c(p)}"
            "@page parte-${p.n}{@top-left{content:\"${p.n} · ${p.title.uppercase().replace("\"", "")}\";color:${c(p)};$line}" +
                "@top-center{content:\"\";$line}@top-right{content:\"\";$line}}.parte-${p.n}{page:parte-${p.n}}"
        }
        val chips = listOf("Ventas y caja", "Caja y bancos", "Inventario", "Báscula", "Facturación electrónica", "Farmacia", "Lavadero", "Empleados")
        val sb = StringBuilder()
        sb.append("""<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Guía de uso · Vitrina POS</title><meta name="description" content="Guía de uso de Vitrina POS paso a paso: vender, cobrar, caja y bancos, báscula y más.">
<meta name="theme-color" content="#0B5E4E"><link rel="icon" href="/sitio/a/logo.svg?v=$ver" type="image/svg+xml">
<link rel="stylesheet" href="/guia/a/guia.css?v=$ver"><style>$pageRules</style></head>
<body class="${if (print) "imprimir" else "web"}">
""")
        if (print) sb.append("""<div class="aviso-imprimir"><div><b>Versión para imprimir.</b> Para guardarla en PDF, toca <b>Guardar como PDF</b> y en la ventana elige <b>Guardar como PDF</b> en "Destino" (o "Impresora").</div>
<div class="acciones"><button type="button" id="imprimir">Guardar como PDF</button><a href="/guia">Volver a la guía</a></div></div>
""")
        else sb.append("""<header class="barra"><div class="in"><a class="logo" href="/sitio"><img src="/sitio/a/logo.svg?v=$ver" alt="" width="32" height="32"><span>Vitrina POS <small>Guía de uso</small></span></a>
<label class="buscar"><span aria-hidden="true">🔎</span><input id="buscar" type="search" placeholder="Buscar: caja, PIN, báscula…" autocomplete="off" aria-label="Buscar en la guía"></label>
<a class="pdf" href="/guia/imprimir#pdf">Descargar en PDF</a></div></header>
""")
        sb.append("<div class=\"marco\">")
        if (!print) {
            // Índice de la izquierda por partes: cada parte es un título con su número de color y se abre con un toque;
            // sus secciones van debajo, más pequeñas, con una línea guía. Sin JavaScript salen todas abiertas.
            sb.append("<nav class=\"lateral\" aria-label=\"Contenido\"><a class=\"arriba\" href=\"#contenido\">Contenido</a>")
            parts.forEach { p ->
                sb.append("<div class=\"lp${if (p.soon) " pronto" else ""}\" data-p=\"${p.n}\" style=\"--c:${c(p)};--s:${p.soft}\">")
                sb.append("<button type=\"button\" class=\"lh\" aria-expanded=\"true\"><i>${p.n}</i><span>${esc(p.title)}</span><em class=\"ct\" hidden></em><b class=\"ar\" aria-hidden=\"true\"></b></button>")
                sb.append("<div class=\"lsub\">")
                if (p.soon) sb.append("<small>Próximamente</small>")
                p.sections.forEach { s -> sb.append("<a class=\"ls\" href=\"#${s.num}\"><b>${s.num}</b>${esc(s.title)}</a>") }
                sb.append("</div></div>")
            }
            sb.append("<div class=\"todas\"><button type=\"button\" id=\"abrir-todas\">Abrir todas</button> · <button type=\"button\" id=\"cerrar-todas\">Cerrar todas</button></div></nav>")
        }
        sb.append("<main>")
        // Portada.
        sb.append("""<section class="portada"><div class="cov"><div class="lg" aria-hidden="true">🛒</div><h1>Guía de uso<br>Vitrina POS</h1>
<p>Paso a paso para vender, cobrar, facturar y controlar tu negocio.</p>
<p class="ver">Versión $ver${if (idx.date.isNotBlank()) " · " + esc(idx.date) else ""} · Para Android, Windows y Mac</p>
<div class="chips">${chips.joinToString("") { "<span>$it</span>" }}</div></div></section>
""")
        // Índice por colores.
        sb.append("<section class=\"indice\" id=\"contenido\"><h2>Contenido</h2><p class=\"sub\">Cada parte del programa tiene su color. Búscalo arriba de cada página.</p>")
        parts.forEach { p ->
            val head = "<div class=\"n\">${p.n}</div><b>${esc(p.title)}</b><span>${esc(p.about)}</span>${if (p.soon) "<em>Próximamente</em>" else ""}"
            sb.append("<div class=\"ip${if (p.soon) " pronto" else ""}\" style=\"--c:${c(p)};--s:${p.soft}\">")
            sb.append(if (p.soon) "<div class=\"fila\">$head</div>" else "<a class=\"fila\" href=\"#parte-${p.n}\">$head</a>")
            if (p.sections.isNotEmpty()) sb.append("<div class=\"secs\">" + p.sections.joinToString("") { "<a href=\"#${it.num}\"><i>${it.num}</i>${esc(it.title)}</a>" } + "</div>")
            sb.append("</div>")
        }
        sb.append("</section>\n<div id=\"resultados\" class=\"resultados\" hidden></div><p id=\"sin-resultados\" class=\"sin\" hidden>No encontramos nada con esas palabras. Prueba con otra, por ejemplo: <b>caja</b>, <b>PIN</b> o <b>transferencia</b>.</p>\n")
        // Las partes y sus secciones.
        parts.filter { !it.soon }.forEach { p ->
            sb.append("<div class=\"parte parte-${p.n}\" id=\"parte-${p.n}\" style=\"--c:${c(p)};--s:${p.soft}\">")
            sb.append("<header class=\"abre\"><small>Parte ${p.n}</small><h2>${esc(p.title)}</h2><ol>" +
                p.sections.joinToString("") { "<li><a href=\"#${it.num}\">${it.num} ${esc(it.title)}</a></li>" } + "</ol></header>")
            p.sections.forEach { s ->
                sb.append("<section class=\"sec\" id=\"${s.num}\"><header class=\"band\"><small>${p.n} · ${esc(p.title)}</small><h2><span>${s.num}</span> ${esc(s.title)}</h2></header>")
                sb.append("<div class=\"cuerpo\">").append(if (print) s.body.replace(" loading=\"lazy\"", "") else s.body).append("</div></section>\n")
            }
            sb.append("</div>\n")
        }
        sb.append("</main></div>")
        sb.append("<footer class=\"pie\"><span>Vitrina POS · Guía de uso</span><span>Versión $ver${if (idx.date.isNotBlank()) " · " + esc(idx.date) else ""}</span>${if (print) "" else "<a href=\"/sitio\">Página de Vitrina POS</a>"}</footer>")
        sb.append("<script src=\"/guia/a/guia.js?v=$ver\"></script></body></html>")
        return sb.toString()
    }

    /** Archivos de la guía: su diseño y las capturas. */
    fun asset(name: String): Pair<ByteArray, ContentType>? {
        val type = when {
            name == "guia.css" -> ContentType.Text.CSS
            name == "guia.js" -> ContentType.Application.JavaScript
            Regex("[a-z0-9-]+\\.webp").matches(name) -> ContentType("image", "webp")
            Regex("[a-z0-9-]+\\.png").matches(name) -> ContentType.Image.PNG
            Regex("[a-z0-9-]+\\.jpg").matches(name) -> ContentType.Image.JPEG
            else -> return null
        }
        val path = if (name.endsWith(".css") || name.endsWith(".js")) name else "capturas/$name"
        return res(path)?.readBytes()?.let { it to type }
    }
}

private suspend fun ApplicationCall.guiaPage(print: Boolean) {
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "strict-origin-when-cross-origin")
    response.headers.append("Cache-Control", "public, max-age=300")
    respondText(Guia.page(print), ContentType.Text.Html)
}

fun Route.guiaRoutes() {
    get("/guia") { call.guiaPage(false) }
    get("/guia/") { call.guiaPage(false) }
    get("/guia/imprimir") { call.guiaPage(true) }
    get("/guia/a/{archivo}") {
        val (bytes, type) = Guia.asset(call.parameters["archivo"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.response.headers.append("Cache-Control", "public, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondBytes(bytes, type)
    }
}
