package com.vitrinapos.server

import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.TemplateList
import com.vitrinapos.net.ErrorBody
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import org.slf4j.LoggerFactory

/**
 * Plantillas de productos por tipo de negocio: los CSV de resources/plantillas/ (los revisa y cambia el dueño de Vitrina).
 * La app las baja de /v1/plantillas/{tipo} para "Catálogo listo para tu negocio"; la página web las ofrece en /sitio/plantillas
 * (con "Bajar Excel"). Son públicas: no llevan datos de nadie. Un tipo sin su archivo no sale en ningún lado (ni en la
 * lista de la app ni en la página): así se pueden agregar tipos nuevos antes de tener la lista.
 */
object Plantillas {
    private val log = LoggerFactory.getLogger("Plantillas")

    /** Se leen una vez (están dentro del programa); una fila mala se anota en el registro y la plantilla igual sale. */
    private val loaded: Map<String, ProductTemplate> by lazy { load { id -> Plantillas::class.java.getResource("/plantillas/$id.csv")?.readText() } }

    /** Lee las plantillas con [read] (el texto del CSV de cada tipo, o null si no hay archivo: ese tipo no sale). */
    fun load(read: (String) -> String?): Map<String, ProductTemplate> =
        ProductTemplates.kinds.mapNotNull { k ->
            val text = read(k.id) ?: return@mapNotNull null
            val (t, problems) = ProductTemplates.parseCsv(k.id, k.title, text)
            if (problems.isNotEmpty()) log.warn("Plantilla {}: {}", k.id, problems.take(10).joinToString(" · "))
            if (t.items.isEmpty()) null else k.id to t
        }.toMap()

    fun template(id: String): ProductTemplate? = loaded[id]

    private val TIPO = Regex("^[a-z0-9][a-z0-9-]{0,40}$")
    private val ARCHIVO = Regex("^[a-z0-9][a-z0-9._-]{0,120}\\.(webp|jpg|png)$")

    /**
     * La foto de un producto de la lista (resources/plantillas/fotos/{tipo}/{archivo}). Solo nombres sencillos (letras,
     * números, punto, guion) y .webp, .jpg o .png: nada de "..", barras ni otras carpetas. Null = no existe o no se permite.
     */
    fun photo(tipo: String, archivo: String, read: (String) -> ByteArray? = { Plantillas::class.java.getResource(it)?.readBytes() }): Pair<ByteArray, ContentType>? {
        if (!TIPO.matches(tipo) || !ARCHIVO.matches(archivo) || ".." in archivo) return null
        val type = when (archivo.substringAfterLast('.')) { "webp" -> ContentType.parse("image/webp"); "png" -> ContentType.Image.PNG; else -> ContentType.Image.JPEG }
        return read("/plantillas/fotos/$tipo/$archivo")?.let { it to type }
    }

    fun all(from: Map<String, ProductTemplate> = loaded): List<ProductTemplate> = ProductTemplates.kinds.mapNotNull { from[it.id] }

    fun list(from: Map<String, ProductTemplate> = loaded) = TemplateList(all(from).map(ProductTemplates::summary))

    /** El fondo de la figura: el color de la lista bien claro (13 % sobre blanco). */
    private fun soft(argb: Long): String {
        fun ch(shift: Int) = (255 - (255 - ((argb shr shift) and 0xFF).toInt()) * 0.13).toInt()
        return "#%02x%02x%02x".format(ch(16), ch(8), ch(0))
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Las tarjetas de la página: una por tipo de negocio, con "Abrir en Vitrina" y "Bajar Excel". */
    fun cardsHtml(from: Map<String, ProductTemplate> = loaded): String = all(from).joinToString("\n") { t ->
        val k = ProductTemplates.kind(t.id)!!
        val s = ProductTemplates.summary(t)
        """<div class="tcard"><div class="th"><div class="ti" style="background:${soft(k.color)}">${k.emoji}</div><div><b>${esc(t.title)}</b><small>${"%,d".format(s.count)} productos · ${s.categories} categorías</small></div></div>""" +
            """<div class="tb"><a class="btn sm" href="/sitio?plantilla=${t.id}#empezar">Abrir en Vitrina</a><a class="tx" href="/sitio/plantillas/${t.id}.xlsx" download>Bajar Excel</a></div></div>"""
    }
}

private suspend fun ApplicationCall.excel(id: String) {
    val t = Plantillas.template(id) ?: return respond(HttpStatusCode.NotFound, ErrorBody(error = "Esa plantilla no existe"))
    val bytes = Sheets.writeXlsx(listOf("Productos" to ProductTemplates.sheet(t)), numeric = setOf(5), widths = listOf(16, 46, 26, 10, 10, 12))
    response.header(HttpHeaders.ContentDisposition, ContentDisposition.Attachment.withParameter(ContentDisposition.Parameters.FileName, "plantilla-${t.id}.xlsx").toString())
    response.header("Cache-Control", "public, max-age=3600")
    respondBytes(bytes, ContentType.parse("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
}

fun Route.plantillasRoutes() {
    get("/v1/plantillas") { call.respond(Plantillas.list()) }
    get("/v1/plantillas/{tipo}") {
        val t = Plantillas.template(call.parameters["tipo"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "Esa plantilla no existe"))
        call.response.header("Cache-Control", "public, max-age=600")
        call.respond(t)
    }
    // Las fotos de los productos de las listas: no cambian (si cambia una, cambia su nombre), se guardan mucho tiempo.
    get("/v1/plantillas/fotos/{tipo}/{archivo}") {
        val (bytes, type) = Plantillas.photo(call.parameters["tipo"].orEmpty(), call.parameters["archivo"].orEmpty())
            ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "Esa foto no existe"))
        call.response.header("Cache-Control", "public, max-age=2592000, immutable")
        call.respondBytes(bytes, type)
    }
    get("/sitio/plantillas/{archivo}") {
        val name = call.parameters["archivo"].orEmpty()
        if (!name.endsWith(".xlsx")) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.excel(name.removeSuffix(".xlsx"))
    }
}
