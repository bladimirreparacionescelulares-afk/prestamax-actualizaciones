package com.vitrinapos.server

import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** La app Vitrina Pedidos para Android: assetlinks.json y su descarga desde la página. */
class AppPedidosTest {
    private val fp1 = "AB:CD:" + List(30) { "0F" }.joinToString(":")
    private val fp2 = List(32) { "1a" }.joinToString("")

    @AfterTest
    fun reset() {
        AppPedidos.fromEnv = { System.getenv("PEDIDOS_APP_SHA256") }
        AppPedidos.fromResource = { AppPedidos::class.java.getResource("/pedidos/assetlinks-sha256.txt")?.readText() }
        Sitio.forgetDownloads()
    }

    private fun links(env: String?, resource: String?, check: suspend (HttpStatusCode, String) -> Unit) = testApplication {
        AppPedidos.fromEnv = { env }
        AppPedidos.fromResource = { resource }
        application {
            install(ContentNegotiation) { json() }
            routing { appPedidosRoutes() }
        }
        val r = client.get("/.well-known/assetlinks.json")
        check(r.status, r.bodyAsText())
    }

    @Test
    fun assetLinksDeLaVariable() = links("$fp1, ${fp2.lowercase()}, basura", "FF".repeat(32)) { status, body ->
        assertEquals(HttpStatusCode.OK, status)
        val t = Json.parseToJsonElement(body).jsonArray.single().jsonObject
        assertEquals("delegate_permission/common.handle_all_urls", t["relation"]!!.jsonArray.single().jsonPrimitive.content)
        val target = t["target"]!!.jsonObject
        assertEquals("android_app", target["namespace"]!!.jsonPrimitive.content)
        assertEquals("com.vitrinapos.pedidos", target["package_name"]!!.jsonPrimitive.content)
        // La variable manda sobre el archivo; las huellas salen en mayúsculas con ":" y lo que no es huella se ignora.
        assertEquals(listOf(fp1, fp2.uppercase().chunked(2).joinToString(":")), target["sha256_cert_fingerprints"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun assetLinksDelArchivoDeGitHub() = links("", "SHA256 de la firma\n$fp1\n") { status, body ->
        assertEquals(HttpStatusCode.OK, status)
        assertTrue(body.contains("\"sha256_cert_fingerprints\":[\"$fp1\"]"), body)
    }

    @Test
    fun sinHuellaNoHayAssetLinks() {
        links(null, null) { status, _ -> assertEquals(HttpStatusCode.NotFound, status) }
        links("no-es-una-huella", "AB:CD") { status, _ -> assertEquals(HttpStatusCode.NotFound, status) }
    }

    private fun asset(name: String, size: Long = 1000) =
        """{"name":"$name","size":$size,"browser_download_url":"https://github.com/x/releases/download/t/$name"}"""
    private fun release(tag: String, vararg assets: String, draft: Boolean = false, pre: Boolean = false) =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$pre,"assets":[${assets.joinToString(",")}]}"""

    private val releases = Json.parseToJsonElement("""[
        ${release("pedidos-v1.2.0", asset("VitrinaPedidos-1.2.0.apk"), draft = true)},
        ${release("vitrina-v1.106.0", asset("VitrinaPOS-1.106.0.apk"), pre = true)},
        ${release("vitrina-v1.105.0", asset("VitrinaPedidos-1.0.0.apk"), asset("VitrinaPOS-1.105.0.apk"), asset("Vitrina.POS-1.105.0.msi"), asset("Vitrina.POS-1.105.0-Mac-Apple.dmg"), asset("Vitrina.POS-1.105.0-Mac-Intel.dmg"))},
        ${release("vitrina-servidor", asset("vitrina-server.tar"))},
        ${release("pedidos-v1.0.0", asset("VitrinaPedidos-1.0.0.apk", 309_726))},
        ${release("pedidos-v1.1.0", asset("notas.txt"))},
        ${release("pedidos-v0.9.0", asset("VitrinaPedidos-0.9.0.apk"))},
        ${release("v1.0.4", asset("PrestaMax.apk"))}
    ]""").jsonArray

    @Test
    fun descargasDeGitHub() {
        val l = Sitio.releaseLinks(releases)
        assertEquals("1.105.0", l["version"])
        // Vitrina POS: solo su APK (aunque otro .apk venga primero en la entrega).
        assertEquals("https://github.com/x/releases/download/t/VitrinaPOS-1.105.0.apk", l["android"])
        assertTrue(l["windows"]!!.endsWith(".msi") && l["mac-apple"]!!.contains("Apple") && l["mac-intel"]!!.contains("Intel"))
        // Vitrina Pedidos: la pedidos-v más nueva que tenga su APK (sin borradores).
        assertEquals("https://github.com/x/releases/download/t/VitrinaPedidos-1.0.0.apk", l["pedidos"])
        assertEquals("1.0.0", l["pedidos-version"])
        assertEquals("309726", l["pedidos-size"])
        // Sin entrega de Vitrina Pedidos: no hay enlace (la página abre /pedidos).
        val solo = Sitio.releaseLinks(JsonArray(releases.filter { !it.jsonObject["tag_name"]!!.jsonPrimitive.content.startsWith("pedidos-v") }))
        assertNull(solo["pedidos"])
        assertEquals("1.105.0", solo["version"])
    }

    @Test
    fun detalleDelBotonYBusquedaPorPaginas() = runBlocking {
        assertEquals("Archivo APK · gratis", Sitio.pedidosDetail(null))
        assertEquals("Archivo APK · 303 KB · versión 1.0.0", Sitio.pedidosDetail("1.0.0" to 309_726))
        assertEquals("Archivo APK · 2.1 MB · versión 1.1.0", Sitio.pedidosDetail("1.1.0" to 2_200_000))
        // La entrega de Vitrina Pedidos quedó en la segunda página (muchas versiones de Vitrina POS encima).
        val pages = mutableListOf<Int>()
        val vitrina = Json.parseToJsonElement("[" + (1..100).joinToString(",") { release("vitrina-v1.$it.0", asset("VitrinaPOS-1.$it.0.apk")) } + "]").jsonArray
        val github = Sitio.releasesPage
        Sitio.forgetDownloads()
        Sitio.releasesPage = { p -> pages += p; if (p == 1) vitrina else Json.parseToJsonElement("[" + release("pedidos-v1.0.0", asset("VitrinaPedidos-1.0.0.apk", 2_000_000)) + "]").jsonArray }
        try {
            assertTrue(Sitio.downloadUrl("pedidos")!!.endsWith("VitrinaPedidos-1.0.0.apk"))
            assertTrue(Sitio.downloadUrl("android")!!.endsWith("VitrinaPOS-1.100.0.apk"))
            assertEquals(listOf(1, 2), pages)
            assertEquals("Archivo APK · 1.9 MB · versión 1.0.0", Sitio.vars()["PEDIDOS_APK"])
            val home = Sitio.page("")!!
            assertTrue(home.contains("href=\"/sitio/descargar/pedidos\"") && home.contains("versión 1.0.0"))
            assertFalse(home.contains("{{"))
            // Sin GitHub: ningún enlace (la ruta abre /pedidos o la lista de entregas).
            Sitio.releasesPage = { p -> error("sin GitHub ($p)") }
            Sitio.forgetDownloads()
            assertNull(Sitio.downloadUrl("pedidos"))
        } finally {
            Sitio.releasesPage = github
            Sitio.forgetDownloads()
        }
    }
}
