package com.vitrinapos.server

import com.vitrinapos.net.ErrorBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.host
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.request.receive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import com.vitrinapos.data.BusinessType
import com.vitrinapos.net.SignupRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * La página web pública de Vitrina POS: qué es, planes (los precios salen del panel), descargas y las páginas legales
 * (términos, privacidad, reembolsos) que piden los bancos. Se ve en /sitio en cualquier dominio del servidor y en la
 * raíz del dominio propio (SITIO_HOST). Los datos del negocio (nombre legal, RNC, contacto) salen del archivo de
 * configuración del servidor (comando vitrina-sitio), no del código.
 */
object Sitio {
    private val pages = mapOf(
        "" to ("inicio" to "Vitrina POS · Sistema de ventas y facturación para negocios en República Dominicana"),
        "terminos" to ("terminos" to "Términos de uso y licencia · Vitrina POS"),
        "privacidad" to ("privacidad" to "Política de privacidad · Vitrina POS"),
        "reembolsos" to ("reembolsos" to "Reembolsos y cancelación · Vitrina POS"),
        "plantillas" to ("plantillas" to "Catálogo listo: productos dominicanos por tipo de negocio · Vitrina POS"),
    )
    private val legalPages = setOf("terminos", "privacidad", "reembolsos")
    private val assets = mapOf("sitio.css" to ContentType.Text.CSS, "sitio.js" to ContentType.Application.JavaScript)

    /**
     * Los datos se leen de /etc/vitrina/sitio.conf (líneas CLAVE=valor, en UTF-8, para que los acentos salgan bien;
     * lo escribe el comando vitrina-sitio). Si una clave no está ahí, se busca en las variables del servidor.
     */
    private fun file() = java.io.File(System.getProperty("vitrina.sitio") ?: System.getenv("SITIO_ARCHIVO") ?: "/etc/vitrina/sitio.conf")
    @Volatile private var conf: Pair<Long, Map<String, String>> = -1L to emptyMap()
    private fun confValues(): Map<String, String> {
        val f = file()
        val stamp = if (f.isFile) f.lastModified() else 0L
        if (conf.first != stamp) conf = stamp to (if (stamp == 0L) emptyMap() else runCatching {
            f.readLines(Charsets.UTF_8).mapNotNull { l -> l.trim().takeIf { !it.startsWith("#") && it.contains('=') }?.let { it.substringBefore('=').trim() to it.substringAfter('=').trim() } }.toMap()
        }.getOrDefault(emptyMap()))
        return conf.second
    }
    private fun env(k: String) = confValues()[k]?.takeIf { it.isNotBlank() } ?: System.getenv(k)?.trim().orEmpty()

    /**
     * /.well-known/security.txt (RFC 9116): a quién avisar si alguien encuentra una falla de seguridad. Usa el mismo correo
     * público del sitio (SITIO_CORREO) y la página de contacto; vence a los 12 meses y se renueva sola cada día.
     */
    fun securityTxt(origin: String, now: java.time.Instant = java.time.Instant.now()): String {
        val exp = now.plus(java.time.Duration.ofDays(365)).truncatedTo(java.time.temporal.ChronoUnit.DAYS)
        return buildString {
            env("SITIO_CORREO").takeIf { it.contains('@') }?.let { append("Contact: mailto:").append(it).append('\n') }
            append("Contact: ").append(origin).append("/sitio#contacto\n")
            append("Expires: ").append(exp).append('\n')
            append("Preferred-Languages: es, en\n")
            append("Canonical: ").append(origin).append("/.well-known/security.txt\n")
            append("Policy: ").append(origin).append("/sitio/privacidad\n")
        }
    }

    /** Los datos públicos del negocio para las páginas. */
    fun vars(): Map<String, String> {
        val wa = env("SITIO_WHATSAPP")
        return mapOf(
            "NOMBRE" to env("SITIO_NOMBRE").ifBlank { "Vitrina POS" }, "LEGAL" to env("SITIO_NOMBRE"),
            "CONTACTO" to listOf("SITIO_WHATSAPP", "SITIO_CORREO", "SITIO_DIRECCION", "SITIO_HORARIO").firstOrNull { env(it).isNotBlank() }?.let { "1" }.orEmpty(),
            "RNC" to env("SITIO_RNC"), "DIRECCION" to env("SITIO_DIRECCION"), "WHATSAPP" to wa,
            "WA" to wa.filter { it.isDigit() }.let { if (it.length == 10) "1$it" else it },
            "CORREO" to env("SITIO_CORREO"), "HORARIO" to env("SITIO_HORARIO"),
            "CIUDAD" to env("SITIO_CIUDAD").ifBlank { "Santo Domingo, Distrito Nacional" },
            "FECHA" to env("SITIO_FECHA").ifBlank { "diciembre de 2026" },
            "ADS" to adsTag(),
            "PEDIDOS_APK" to pedidosDetail(),
        )
    }

    /** Debajo del botón de descarga de Vitrina Pedidos: "Archivo APK · 302 KB · versión 1.0.0" (lo último visto en GitHub). */
    fun pedidosDetail(known: Pair<String, Long>? = pedidosKnown()): String {
        val (v, size) = known ?: return "Archivo APK · gratis"
        val peso = when {
            size <= 0 -> null
            size < 1_048_576 -> "${(size + 1023) / 1024} KB"
            else -> String.format(java.util.Locale.US, "%.1f MB", size / 1_048_576.0)
        }
        return listOfNotNull("Archivo APK", peso, "versión $v").joinToString(" · ")
    }

    /**
     * Google Ads (opcional, comando vitrina-sitio): la etiqueta de Google "GTM-XXXX" (cuentas nuevas) o "AW-123456789"
     * / "AW-123456789/etiqueta". Cada cuenta creada abre /sitio/cuenta-creada y avisa el evento submit_lead_form.
     */
    fun adsTag(): String = env("SITIO_ADS").takeIf { ADS.matches(it) }.orEmpty()
    private val ADS = Regex("AW-\\d{6,14}(/[A-Za-z0-9_-]{1,60})?|(GTM|GT|G)-[A-Z0-9]{4,14}")
    /** El script de Google que va en la cabeza de la página según el tipo de etiqueta. */
    private fun adsScript(ads: String) = if (ads.startsWith("GTM-")) "https://www.googletagmanager.com/gtm.js?id=$ads"
        else "https://www.googletagmanager.com/gtag/js?id=${ads.substringBefore('/')}"

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** {{X}} = el valor; {{#X}}…{{/X}} solo si X tiene valor; {{^X}}…{{/X}} solo si no tiene. */
    fun render(text: String, v: Map<String, String>): String {
        var t = text
        val section = Regex("""\{\{([#^])(\w+)}}(.*?)\{\{/\2}}""", RegexOption.DOT_MATCHES_ALL)
        // Se repite hasta que no quede ninguna (una sección puede tener otras adentro).
        repeat(5) {
            t = section.replace(t) { m ->
                val has = v[m.groupValues[2]].orEmpty().isNotBlank()
                if ((m.groupValues[1] == "#") == has) m.groupValues[3] else ""
            }
        }
        return Regex("""\{\{(\w+)}}""").replace(t) { esc(v[it.groupValues[1]].orEmpty()) }
    }

    fun isSiteHost(call: ApplicationCall): Boolean {
        val h = call.request.host().lowercase().removePrefix("www.")
        return env("SITIO_HOST").split(',').map { it.trim().lowercase().removePrefix("https://").removePrefix("www.").trimEnd('/') }.any { it.isNotEmpty() && it == h }
    }

    private fun res(name: String) = Sitio::class.java.getResource("/sitio/$name")

    /** [origin] = "https://dominio" de quien pide la página: WhatsApp y Facebook necesitan la imagen con la dirección completa. */
    fun page(name: String, origin: String = ""): String? {
        val (file, title) = pages[name] ?: return null
        val body = res("$file.html")?.readText()?.replace("<!--TARJETAS-->", Plantillas.cardsHtml()) ?: return null
        val v = vars()
        val legal = name in legalPages
        val inner = name != ""
        val toc = if (!legal) "" else """<nav class="toc">""" + listOf("terminos" to "Términos de uso y licencia", "privacidad" to "Política de privacidad", "reembolsos" to "Reembolsos y cancelación")
            .joinToString("") { (k, t) -> """<a href="/sitio/$k"${if (k == name) " class=\"on\"" else ""}>$t</a>""" } + "{{#CONTACTO}}<a href=\"/sitio#contacto\">Contacto</a>{{/CONTACTO}}</nav>"
        val main = if (legal) """<main class="in legal">$toc<article class="doc">$body</article></main>""" else if (inner) """<main class="in tpl">$body</main>""" else "<main>$body</main>"
        val cover = if (inner) "" else res("portada.html")?.readText().orEmpty()
        // La versión en las direcciones del diseño: al publicar una nueva, el navegador no usa la vieja que tenía guardada.
        val ver = com.vitrinapos.AppInfo.VERSION
        val ads = v["ADS"].orEmpty()
        val html = """<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>$title</title><meta name="description" content="Vitrina POS: punto de venta con facturación electrónica e-CF de la DGII, inventario, empleados y contabilidad para negocios en República Dominicana. Funciona sin internet.">
<meta name="theme-color" content="#0B5E4E"><link rel="icon" href="/sitio/a/logo.svg?v=$ver" type="image/svg+xml">
<meta property="og:type" content="website"><meta property="og:site_name" content="Vitrina POS"><meta property="og:locale" content="es_DO">
<meta property="og:title" content="${if (inner) title else "Vitrina POS · Sistema de ventas y facturación"}"><meta property="og:description" content="Punto de venta con facturación electrónica de la DGII, inventario, caja y empleados para negocios en República Dominicana. Pruébalo gratis.">
<meta property="og:url" content="$origin/sitio${if (inner) "/$name" else ""}"><meta property="og:image" content="$origin/sitio/a/compartir.jpg?v=$ver"><meta property="og:image:secure_url" content="$origin/sitio/a/compartir.jpg?v=$ver">
<meta property="og:image:type" content="image/jpeg"><meta property="og:image:width" content="1200"><meta property="og:image:height" content="630"><meta property="og:image:alt" content="Vitrina POS en la computadora y el celular">
<meta name="twitter:card" content="summary_large_image"><meta name="twitter:image" content="$origin/sitio/a/compartir.jpg?v=$ver">
<link rel="apple-touch-icon" href="/sitio/a/icono.png?v=$ver"><link rel="icon" href="/sitio/a/icono.png?v=$ver" type="image/png" sizes="512x512">
<link rel="stylesheet" href="/sitio/a/sitio.css?v=$ver"><link rel="stylesheet" href="/sitio/a/precios.css?v=$ver">{{#ADS}}<script async src="${adsScript(ads)}"></script>{{/ADS}}</head><body class="${if (inner) "page" else "home"}"{{#ADS}} data-ads="{{ADS}}"{{/ADS}}>
<header class="top"><div class="in nav"><a class="logo" href="/sitio"><img src="/sitio/a/logo.svg?v=$ver" alt="" width="38" height="38">Vitrina POS</a>
<nav class="links" id="links"><a href="/sitio#funciones">Funciones</a><a href="/sitio#para-quien">Para quién</a><a href="/sitio#planes-precios">Planes</a><a href="/sitio/plantillas"${if (name == "plantillas") " class=\"on\"" else ""}>Plantillas</a><a href="/sitio#preguntas">Preguntas</a>{{#CONTACTO}}<a href="/sitio#contacto">Contacto</a>{{/CONTACTO}}<a class="mc" href="/cuenta">Mi cuenta</a></nav>
<a class="btn sm" href="/sitio#empezar">Prueba gratis</a><button class="menu" id="menu" aria-label="Menú">☰</button></div>$cover</header>
$main
<footer><div class="in fgrid">
<div><a class="logo" href="/sitio"><img src="/sitio/a/logo.svg?v=$ver" alt="" width="32" height="32">Vitrina POS</a>{{#LEGAL}}{{LEGAL}}{{/LEGAL}}{{#RNC}} · <span class="nw">RNC {{RNC}}</span>{{/RNC}}{{#LEGAL}}<br>{{/LEGAL}}{{#DIRECCION}}{{DIRECCION}}<br>{{/DIRECCION}}Hecho en República Dominicana</div>
<div><b>Producto</b><a href="/sitio#funciones">Funciones</a><a href="/sitio#planes-precios">Planes y precios</a><a href="/sitio#preguntas">Preguntas</a><a href="/sitio/plantillas">Plantillas de productos</a><a href="/guia">Guía de uso</a><a href="/sitio#descargar">Descargar</a><a href="/sitio#app-clientes">App para tus clientes</a></div>
<div><b>Legal</b><a href="/sitio/terminos">Términos de uso</a><a href="/sitio/privacidad">Privacidad</a><a href="/sitio/reembolsos">Reembolsos y cancelación</a></div>
{{#CONTACTO}}<div><b>Contacto</b>{{#WHATSAPP}}<a href="https://wa.me/{{WA}}">WhatsApp {{WHATSAPP}}</a>{{/WHATSAPP}}{{#CORREO}}<a href="mailto:{{CORREO}}">{{CORREO}}</a>{{/CORREO}}{{#HORARIO}}<span>{{HORARIO}}</span>{{/HORARIO}}</div>{{/CONTACTO}}
</div><div class="copy">© 2026 {{NOMBRE}}. Todos los derechos reservados.</div></footer>
<script src="/sitio/a/precios.js?v=$ver"></script><script src="/sitio/a/sitio.js?v=$ver"></script></body></html>"""
        return render(html.replace(".jpg\"", ".jpg?v=$ver\""), v)
    }

    // ---------- Registro desde la página ----------

    /** "20 de diciembre de 2026" en la hora de República Dominicana. */
    fun dateEs(ms: Long): String = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.of("America/Santo_Domingo"))
        .format(java.time.format.DateTimeFormatter.ofPattern("d 'de' MMMM 'de' yyyy", java.util.Locale.forLanguageTag("es-DO")))

    /** El correo de bienvenida: cómo descargar la app y entrar. */
    fun welcomeText(first: String, business: String, email: String, until: Long?, trialDays: Int, origin: String): String {
        val v = vars()
        val trial = when {
            until != null -> "Tienes $trialDays días gratis, hasta el ${dateEs(until)}."
            trialDays > 0 -> "Tienes $trialDays días gratis."
            else -> ""
        }
        val help = buildList {
            if (v["WHATSAPP"].orEmpty().isNotBlank()) add("WhatsApp: ${v["WHATSAPP"]} (https://wa.me/${v["WA"]})")
            if (v["CORREO"].orEmpty().isNotBlank()) add("Correo: ${v["CORREO"]}")
        }
        return buildString {
            append("Hola, $first:\n\n")
            append("Tu cuenta de Vitrina POS para $business ya está creada. $trial\n\n")
            append("1. Descarga la app en el equipo donde vas a vender:\n")
            append("   Android: $origin/sitio/descargar/android\n")
            append("   Windows: $origin/sitio/descargar/windows\n")
            append("   Mac (Apple): $origin/sitio/descargar/mac-apple\n")
            append("   Mac (Intel): $origin/sitio/descargar/mac-intel\n\n")
            append("2. Abre la app y toca \"Ya tengo cuenta: entrar\".\n")
            append("3. Entra con este correo ($email) y la contraseña que elegiste.\n\n")
            append("Puedes agregar tus productos a mano o importarlos desde Excel, y empezar a vender.\n\n")
            if (help.isNotEmpty()) append("¿Necesitas ayuda para empezar? Escríbenos:\n" + help.joinToString("\n") { "   $it" } + "\n\n")
            append("Si no creaste esta cuenta, ignora este correo.\n\n— Vitrina POS")
        }
    }

    // ---------- Descargas: el instalador más nuevo publicado en GitHub ----------

    private const val REPO = "bladimirreparacionescelulares-afk/prestamax-actualizaciones"
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build()
    @Volatile private var cache: Pair<Long, Map<String, String>>? = null

    /** La versión más nueva publicada que se conoce (sin buscarla: lo último que se vio en GitHub). */
    @Volatile var latestKnown: String? = null
        private set

    /** La versión más nueva publicada en GitHub (se busca a lo más cada 10 minutos; null si no se pudo saber). */
    suspend fun latestVersion(): String? = links()["version"]

    /**
     * android | windows | mac-apple | mac-intel | pedidos → enlace del archivo (se busca a lo más cada 10 minutos).
     * "pedidos" es el APK de Vitrina Pedidos (la app de los clientes), de su propia entrega pedidos-v<versión>.
     */
    suspend fun downloadUrl(kind: String): String? = links()[kind]

    /** Lo último que se vio del APK de Vitrina Pedidos (versión y tamaño), sin buscarlo; null si todavía no se sabe. */
    fun pedidosKnown(): Pair<String, Long>? = cache?.second?.let { m ->
        val v = m["pedidos-version"] ?: return null
        v to (m["pedidos-size"]?.toLongOrNull() ?: 0L)
    }

    /** De dónde salen las entregas (una página de GitHub); las pruebas lo cambian. */
    internal var releasesPage: (Int) -> JsonArray = ::fetchReleases
    internal fun forgetDownloads() { cache = null }

    private fun fetchReleases(page: Int): JsonArray {
        val req = HttpRequest.newBuilder(URI("https://api.github.com/repos/$REPO/releases?per_page=100&page=$page"))
            .header("Accept", "application/vnd.github+json").header("User-Agent", "VitrinaPOS-sitio").timeout(Duration.ofSeconds(10)).build()
        return Json.parseToJsonElement(http.sendWithin(req, HttpResponse.BodyHandlers.ofString()).body()).jsonArray
    }

    private suspend fun links(): Map<String, String> {
        val now = System.currentTimeMillis()
        return cache?.takeIf { now - it.first < 600_000 }?.second ?: withContext(Dispatchers.IO) {
            runCatching {
                // La entrega de Vitrina Pedidos casi nunca cambia: con muchas versiones de Vitrina POS encima puede quedar
                // más atrás; se miran hasta 3 páginas buscándola.
                val all = mutableListOf<JsonElement>()
                for (page in 1..3) {
                    val arr = releasesPage(page)
                    all.addAll(arr)
                    if (arr.size < 100 || all.any { it.jsonObject["tag_name"]?.jsonPrimitive?.content.orEmpty().startsWith("pedidos-v") }) break
                }
                releaseLinks(JsonArray(all))
            }.getOrDefault(emptyMap()).also { if (it.isNotEmpty()) { cache = now to it; it["version"]?.let { v -> latestKnown = v } } }
        }
    }

    /**
     * Las entregas de GitHub (la lista que da /releases) → los enlaces de descarga. Vitrina POS: la vitrina-v más nueva
     * (sin borradores ni prerelease); su APK es el que empieza con "VitrinaPOS". Vitrina Pedidos: la pedidos-v más nueva
     * (sin borradores) con su VitrinaPedidos-*.apk.
     */
    fun releaseLinks(arr: JsonArray): Map<String, String> {
        fun ver(t: String) = t.substringAfter("-v").split('.').map { it.toIntOrNull() ?: 0 }.let { it + List(3) { 0 } }.take(3).fold(0L) { a, b -> a * 10_000 + b }
        val rels = arr.map { it.jsonObject }
        fun tag(o: JsonObject) = o["tag_name"]?.jsonPrimitive?.content.orEmpty()
        fun flag(o: JsonObject, k: String) = o[k]?.jsonPrimitive?.content == "true"
        fun files(o: JsonObject) = (o["assets"] as? JsonArray).orEmpty().map { it.jsonObject }
        fun name(a: JsonObject) = a["name"]?.jsonPrimitive?.content.orEmpty()
        fun url(a: JsonObject?) = a?.get("browser_download_url")?.jsonPrimitive?.content
        return buildMap {
            rels.filter { tag(it).startsWith("vitrina-v") && !flag(it, "draft") && !flag(it, "prerelease") }.maxByOrNull { ver(tag(it)) }?.let { best ->
                val fs = files(best)
                fun pick(f: (String) -> Boolean) = url(fs.firstOrNull { f(name(it)) })
                put("version", tag(best).removePrefix("vitrina-v"))
                pick { it.startsWith("VitrinaPOS") && it.endsWith(".apk") }?.let { put("android", it) }
                pick { it.endsWith(".msi") }?.let { put("windows", it) }
                pick { it.endsWith(".dmg") && it.contains("Apple", true) }?.let { put("mac-apple", it) }
                pick { it.endsWith(".dmg") && it.contains("Intel", true) }?.let { put("mac-intel", it) }
            }
            rels.filter { tag(it).startsWith("pedidos-v") && !flag(it, "draft") }
                .mapNotNull { r -> files(r).firstOrNull { name(it).startsWith("VitrinaPedidos-") && name(it).endsWith(".apk") }?.let { r to it } }
                .maxByOrNull { ver(tag(it.first)) }?.let { (r, apk) ->
                    url(apk)?.let { put("pedidos", it) }
                    put("pedidos-version", tag(r).removePrefix("pedidos-v"))
                    apk["size"]?.jsonPrimitive?.content?.let { put("pedidos-size", it) }
                }
        }
    }

    /** WhatsApp de soporte de Vitrina POS (el de la página), o vacío. */
    fun supportLink(): String = vars()["WA"].orEmpty().takeIf { it.isNotBlank() }?.let { "https://wa.me/$it" }.orEmpty()
}

private suspend fun ApplicationCall.sitioPage(name: String) {
    val html = Sitio.page(name, siteOrigin()) ?: return respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
    // Con Google Ads activo se permiten sus direcciones (para contar los registros); sin él, nada de afuera.
    val g = if (Sitio.adsTag().isEmpty()) "" else " https://www.googletagmanager.com https://www.googleadservices.com https://googleads.g.doubleclick.net https://www.google.com https://pagead2.googlesyndication.com https://ad.doubleclick.net"
    val frames = if (g.isEmpty()) "" else " frame-src https://td.doubleclick.net https://www.googletagmanager.com;"
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'$g; style-src 'self' 'unsafe-inline'; img-src 'self' data:$g${if (g.isEmpty()) "" else " https://www.google.com.do"}; connect-src 'self'$g;$frames frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "strict-origin-when-cross-origin")
    response.headers.append("Cache-Control", "public, max-age=300")
    respondText(html, ContentType.Text.Html)
}

/** Raíz del dominio propio de la página (lo demás del servidor sigue igual). */
suspend fun ApplicationCall.sitioRoot(): Boolean {
    if (!Sitio.isSiteHost(this)) return false
    sitioPage("")
    return true
}

fun Route.sitioRoutes(s: VitrinaServer, loginLimit: RateLimiter) {
    // 20 por hora desde el mismo lugar: las compañías de celular comparten la misma dirección entre muchos clientes.
    val webLimit = RateLimiter(20, 3_600_000)
    get("/sitio") { call.sitioPage("") }
    get("/.well-known/security.txt") { call.respondText(Sitio.securityTxt(call.siteOrigin()), ContentType.Text.Plain.withCharset(Charsets.UTF_8)) }
    // La página a la que pasa el navegador al crear la cuenta: Google Ads cuenta el registro con esta dirección.
    get("/sitio/cuenta-creada") { call.response.headers.append("X-Robots-Tag", "noindex"); call.sitioPage("") }
    post("/sitio/registro") {
        // Prueba gratis desde la página: la misma cuenta que crea la app, más el WhatsApp del dueño.
        val r = runCatching { call.receive<WebSignup>() }.getOrNull() ?: return@post call.respond(HttpStatusCode.BadRequest, WebSignupError("Revisa los datos del formulario"))
        call.webSignup(s, r, loginLimit, webLimit)
    }
    get("/sitio/") { call.sitioPage("") }
    get("/sitio/a/{archivo}") {
        val name = call.parameters["archivo"].orEmpty()
        val type = assets(name) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        val bytes = Sitio::class.java.getResource("/sitio/$name")?.readBytes() ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.response.headers.append("Cache-Control", "public, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondBytes(bytes, type)
    }
    get("/sitio/descargar/{tipo}") {
        val tipo = call.parameters["tipo"].orEmpty()
        val url = Sitio.downloadUrl(tipo)
        // Sin el APK de Vitrina Pedidos publicado (o sin poder ver GitHub), se abre la app en el navegador: ahí se instala igual.
        call.respondRedirect(url ?: if (tipo == "pedidos") "/pedidos" else "https://github.com/bladimirreparacionescelulares-afk/prestamax-actualizaciones/releases")
    }
    get("/sitio/{pagina}") { call.sitioPage(call.parameters["pagina"].orEmpty().takeIf { it in setOf("terminos", "privacidad", "reembolsos", "plantillas") } ?: "?") }
}

private fun assets(name: String): ContentType? = when {
    name == "sitio.css" -> ContentType.Text.CSS
    name == "sitio.js" || name == "precios.js" -> ContentType.Application.JavaScript
    name == "precios.css" -> ContentType.Text.CSS
    name == "logo.svg" -> ContentType.Image.SVG
    name == "icono.png" -> ContentType.Image.PNG
    Regex("[a-z]+\\.jpg").matches(name) -> ContentType.Image.JPEG
    else -> null
}

/** Lo que manda el formulario "Empieza gratis" de la página. web = campo trampa (las personas no lo ven); ms = cuánto tardó en llenarlo. */
@Serializable data class WebSignup(
    val name: String = "", val business: String = "", val type: String = "", val whatsapp: String = "", val email: String = "",
    val password: String = "", val pin: String = "", val plan: String = "", val period: String = "", val accept: Boolean = false,
    val web: String = "", val ms: Long = 0,
)
@Serializable data class WebSignupDone(val ok: Boolean = true, val name: String, val business: String, val plan: String, val until: Long?, val email: String, val trialDays: Int)
/** field = el campo del formulario donde se muestra el error (vacío = arriba del botón). */
/** login = la dirección de Mi cuenta con el correo puesto (el correo ya tiene cuenta). */
@Serializable data class WebSignupError(val error: String, val field: String = "", val ok: Boolean = false, val login: String = "")

private val WEB_EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")

private suspend fun ApplicationCall.webSignup(s: VitrinaServer, r: WebSignup, loginLimit: RateLimiter, webLimit: RateLimiter) {
    suspend fun no(msg: String, field: String = "", code: HttpStatusCode = HttpStatusCode.BadRequest) = respond(code, WebSignupError(msg, field))
    // Robots: llenan el campo escondido o envían en menos de 3 segundos.
    if (r.web.isNotBlank() || r.ms in 0..2_999) return no("No se pudo crear la cuenta. Espera unos segundos y vuelve a intentarlo.")
    if (!loginLimit.allow("alta:" + ip()) || !webLimit.allow("web:" + ip())) return no("Demasiados intentos. Espera un rato y vuelve a intentarlo.", code = HttpStatusCode.TooManyRequests)
    if (!s.signupDay.allow("alta:" + ip())) return no("Se crearon demasiadas cuentas desde esta conexión hoy. Inténtalo mañana o escríbenos por WhatsApp.", code = HttpStatusCode.TooManyRequests)
    val email = r.email.trim().lowercase()
    val wa = r.whatsapp.filter { it.isDigit() }
    when {
        r.name.isBlank() -> return no("Escribe tu nombre", "name")
        r.business.isBlank() -> return no("Escribe el nombre del negocio", "business")
        BusinessType.of(r.type) == null -> return no("Elige el tipo de negocio", "type")
        wa.length !in 10..15 -> return no("Escribe tu WhatsApp con el código de área (ej. 809-555-1234)", "whatsapp")
        !WEB_EMAIL.matches(email) -> return no("Escribe un correo válido", "email")
    }
    Secure.passwordProblem(r.password)?.let { return no(it, "password") }
    if (!r.pin.matches(Regex("\\d{4,6}"))) return no("El PIN lleva de 4 a 6 números", "pin")
    if (!r.accept) return no("Para crear la cuenta acepta los términos y la política de privacidad", "accept")
    // El correo ya tiene cuenta: no se crea otra; se le lleva a Mi cuenta (sin decir nada de la contraseña que escribió).
    if (s.control.accountByEmail(email) != null)
        return respond(HttpStatusCode.Conflict, WebSignupError("Ya tienes cuenta: entra a Mi cuenta", "email", login = "/cuenta?correo=" + java.net.URLEncoder.encode(email, Charsets.UTF_8)))
    val req = SignupRequest(email = email, password = r.password, name = r.name.trim().take(80), businessName = r.business.trim().take(80),
        businessType = r.type, ownerPin = r.pin, plan = r.plan.trim(), period = r.period)
    val biz = try { s.createFromSignup(req, fitPlan = true) } catch (e: ApiError) {
        return no(e.message ?: "No se pudo crear la cuenta", if (e.status == HttpStatusCode.Conflict) "email" else "", e.status)
    }
    val phone = r.whatsapp.trim().take(30)
    s.control.setBusinessContact(biz, phone, "web")
    val sub = s.control.subscription(biz)
    val planName = sub?.planId?.let { s.control.plan(it)?.name } ?: ""
    val origin = siteOrigin()
    val until = sub?.trialUntil
    val first = req.name.substringBefore(' ')
    // Los correos salen aparte para que la persona no espere.
    application.launch(Dispatchers.IO) {
        runCatching { s.mail.send(email, "Bienvenido a Vitrina POS: tu cuenta está lista", Sitio.welcomeText(first, req.businessName, email, until, s.config.trialDays, origin)) }
        runCatching {
            val to = s.monitor.email()
            if (to.isNotBlank()) s.mail.send(to, "Vitrina POS · Registro nuevo desde la página: ${req.businessName}", """
                Se registró un negocio nuevo desde la página web.

                Negocio: ${req.businessName}
                Tipo: ${BusinessType.of(r.type)?.title.orEmpty()}
                Dueño: ${req.name}
                WhatsApp: $phone
                Correo: $email
                Plan: $planName${if (req.period == "anual") " (anual)" else ""}

                Escríbele para ayudarlo a empezar. Lo ves en el panel, en Negocios.
            """.trimIndent())
        }
    }
    respond(HttpStatusCode.Created, WebSignupDone(name = first, business = req.businessName, plan = planName, until = until, email = email, trialDays = s.config.trialDays))
}
