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
 * La app las baja de /v1/plantillas/{tipo} para "Cargar productos de ejemplo"; la página web las ofrece en /sitio/plantillas
 * (con "Bajar Excel"). Son públicas: no llevan datos de nadie.
 */
object Plantillas {
    private val log = LoggerFactory.getLogger("Plantillas")

    /** Se leen una vez (están dentro del programa); una fila mala se anota en el registro y la plantilla igual sale. */
    private val loaded: Map<String, ProductTemplate> by lazy {
        ProductTemplates.kinds.mapNotNull { k ->
            val text = Plantillas::class.java.getResource("/plantillas/${k.id}.csv")?.readText() ?: return@mapNotNull null
            val (t, problems) = ProductTemplates.parseCsv(k.id, k.title, text)
            if (problems.isNotEmpty()) log.warn("Plantilla {}: {}", k.id, problems.take(10).joinToString(" · "))
            k.id to t
        }.toMap()
    }

    fun template(id: String): ProductTemplate? = loaded[id]

    fun all(): List<ProductTemplate> = ProductTemplates.kinds.mapNotNull { loaded[it.id] }

    fun list() = TemplateList(all().map(ProductTemplates::summary))

    private val icons = mapOf("cart" to ("🛒" to "#e2f3ee"), "tools" to ("🔩" to "#fff4dc"), "pharma" to ("💊" to "#e6effc"), "phone" to ("📱" to "#f3e6ff"))

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** Las tarjetas de la página: una por tipo de negocio, con "Abrir en Vitrina" y "Bajar Excel". */
    fun cardsHtml(): String = all().joinToString("\n") { t ->
        val k = ProductTemplates.kind(t.id)!!
        val s = ProductTemplates.summary(t)
        val (ico, bg) = icons[k.icon] ?: ("🛒" to "#e2f3ee")
        """<div class="tcard"><div class="th"><div class="ti" style="background:$bg">$ico</div><div><b>${esc(t.title)}</b><small>${"%,d".format(s.count)} productos · ${s.categories} categorías</small></div></div>""" +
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
    get("/sitio/plantillas/{archivo}") {
        val name = call.parameters["archivo"].orEmpty()
        if (!name.endsWith(".xlsx")) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.excel(name.removeSuffix(".xlsx"))
    }
}
