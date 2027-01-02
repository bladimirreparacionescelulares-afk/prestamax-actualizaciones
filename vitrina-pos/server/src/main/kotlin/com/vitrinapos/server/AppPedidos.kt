package com.vitrinapos.server

import com.vitrinapos.net.ErrorBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/**
 * La app Vitrina Pedidos para Android (módulo pedidosApp): abre /pedidos en Chrome a pantalla completa. Chrome quita la
 * barra de dirección solo si este dominio dice que la app es suya: /.well-known/assetlinks.json con el nombre del
 * paquete y la huella SHA-256 de la firma. La huella sale de la variable PEDIDOS_APP_SHA256 (separadas por comas) o del
 * archivo pedidos/assetlinks-sha256.txt que escribe el flujo de GitHub al compilar el servidor (con la misma llave que
 * firma el APK). Sin ninguna de las dos: 404 (la app abre igual, con la barra).
 */
object AppPedidos {
    const val PACKAGE = "com.vitrinapos.pedidos"
    private val HEX = Regex("[0-9A-F]{64}")

    /** Se pueden cambiar en las pruebas. */
    internal var fromEnv: () -> String? = { System.getenv("PEDIDOS_APP_SHA256") }
    internal var fromResource: () -> String? = { AppPedidos::class.java.getResource("/pedidos/assetlinks-sha256.txt")?.readText() }

    /** "ab:cd:…" o "ABCD…" (64 hex) → "AB:CD:…"; lo que no es una huella se ignora. Separadas por comas, espacios o líneas. */
    fun parse(text: String?): List<String> = text.orEmpty().split(',', ' ', '\n', '\r', '\t', ';')
        .map { it.trim().uppercase().replace(":", "") }
        .filter { HEX.matches(it) }
        .map { it.chunked(2).joinToString(":") }
        .distinct()

    fun fingerprints(): List<String> = parse(fromEnv()).ifEmpty { parse(runCatching { fromResource() }.getOrNull()) }

    /** El JSON estándar de Digital Asset Links, o null si no hay huella. */
    fun assetLinks(fps: List<String> = fingerprints()): String? {
        if (fps.isEmpty()) return null
        val list = fps.joinToString(",") { "\"$it\"" }
        return """[{"relation":["delegate_permission/common.handle_all_urls"],"target":{"namespace":"android_app","package_name":"$PACKAGE","sha256_cert_fingerprints":[$list]}}]"""
    }
}

fun Route.appPedidosRoutes() {
    get("/.well-known/assetlinks.json") {
        val json = AppPedidos.assetLinks() ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.response.headers.append("Cache-Control", "public, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondText(json, ContentType.Application.Json)
    }
}
