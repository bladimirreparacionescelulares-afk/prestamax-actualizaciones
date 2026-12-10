package com.vitrinapos.server

import com.vitrinapos.AppInfo
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** La Guía de uso (/guia): el índice, las secciones con su ancla, la versión, las capturas que faltan y la versión para imprimir. */
class GuiaTest {
    @Test
    fun indiceYSecciones() {
        val idx = Guia.indice
        assertEquals((1..10).toList(), idx.parts.map { it.n })
        // Partes con secciones: Primeros pasos, Vender y cobrar, Caja y bancos, Báscula, Facturación electrónica, Recursos Humanos,
        // cada negocio y Sin internet, copias y seguridad. Las demás, "Próximamente".
        assertEquals(listOf(1, 2, 3, 5, 6, 8, 9, 10), idx.parts.filter { !it.soon }.map { it.n })
        idx.parts.forEach { p -> assertTrue(Regex("#[0-9a-f]{6}").matches(p.color), "color de la parte ${p.n}") }
        val all = idx.parts.flatMap { p -> p.sections.map { p to it } }
        assertEquals(all.size, all.map { it.second.num }.toSet().size, "números de sección repetidos")
        all.forEach { (p, s) ->
            // El número del archivo, el del título y el de la parte coinciden; nada sin convertir.
            assertTrue(s.file.startsWith(s.num + "-"), "${s.file}: el título dice ${s.num}")
            assertEquals(p.n.toString(), s.num.substringBefore('.'), "${s.file} está en la parte ${p.n}")
            assertTrue(s.title.isNotBlank() && !s.title.contains("falta el archivo"), "${s.file}: sin título o sin archivo")
            assertTrue(s.body.contains("<ol class=\"pasos\">"), "${s.file}: sin pasos")
            assertFalse(s.body.contains("**") || s.body.contains("<!--") || s.body.contains("PENDIENTE"), "${s.file}: marcas sin convertir")
            // Los enlaces a otras secciones van a secciones que existen.
            Regex("href=\"#([0-9.]+)\"").findAll(s.body).forEach { m ->
                assertTrue(all.any { it.second.num == m.groupValues[1] }, "${s.file}: enlace a ${m.groupValues[1]}, que no existe")
            }
        }
        // La parte 5 (báscula) ya está completa: sin pendientes escondidos y con todas sus capturas.
        val bascula = idx.parts.single { it.n == 5 }.sections
        assertEquals((1..6).map { "5.$it" }, bascula.map { it.num })
        bascula.forEach { s ->
            assertFalse(Guia::class.java.getResource("/guia/${s.file}")!!.readText().contains("PENDIENTE"), "${s.file}: tiene un pendiente")
            assertTrue(s.missing.isEmpty(), "${s.file}: faltan las capturas ${s.missing}")
        }
        val missing = all.flatMap { it.second.missing }
        if (missing.isNotEmpty()) println("Capturas que faltan en la guía (se ven como recuadro): $missing")
    }

    @Test
    fun formatoDeUnaSeccion() {
        val s = Guia.parse("9.9-prueba.md", """
            # 9.9 Una prueba <b>
            Texto con **negrita**, la tecla `F9` y [un enlace](#2.1).

            > Antes: algo.
            > que sigue.
            > Consejo: un truco.

            1. Primer paso
               Su explicación
               en dos líneas.
            ![Algo que no existe](no-existe-celular)
            2. **Segundo**
            <!-- PENDIENTE: no sale -->
            - uno
            - dos
        """.trimIndent(), hasShot = { null })
        assertEquals("9.9", s.num)
        assertEquals("Una prueba <b>", s.title)
        assertTrue(s.body.contains("<b>negrita</b>") && s.body.contains("<kbd>F9</kbd>") && s.body.contains("<a href=\"#2.1\">un enlace</a>"))
        assertTrue(s.body.contains("class=\"caja antes\"") && s.body.contains("algo. que sigue.") && s.body.contains("class=\"caja consejo\""))
        assertTrue(s.body.contains("<span class=\"n\">1</span><div><b>Primer paso</b><span>Su explicación en dos líneas.</span>"))
        assertTrue(s.body.contains("<b>Segundo</b>") && s.body.contains("<li>uno</li><li>dos</li>"))
        assertFalse(s.body.contains("PENDIENTE"))
        // Sin la captura, un recuadro discreto (y la página no se rompe).
        assertEquals(listOf("no-existe-celular"), s.missing)
        assertTrue(s.body.contains("Captura pendiente: Algo que no existe"))
        val idx = Guia.Indice("Enero 2027", listOf(Guia.Parte(9, "#5f6b68", "Prueba", "algo", listOf(s)), Guia.Parte(10, "#16201d", "Luego", "", emptyList())))
        val html = Guia.page(false, idx)
        assertTrue(html.contains("id=\"9.9\"") && html.contains("Captura pendiente") && html.contains("Próximamente") && html.contains("Enero 2027"))
        assertFalse(html.contains("<b>\"") || html.contains("Una prueba <b>"), "el título se escapa")
        assertEquals("#e6f1ef", Guia.mix("#0e7c66", 0.10))
    }

    @Test
    fun paginaWebEImprimir() {
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        try {
            testApplication {
                application { vitrinaApi(server) }
                // En el dominio de la API y en el de la página: la misma guía.
                for (host in listOf("api.facturaprord.online", "facturaprord.online")) {
                    val r = client.get("/guia") { header(HttpHeaders.Host, host) }
                    assertEquals(HttpStatusCode.OK, r.status, host)
                    val html = r.bodyAsText()
                    assertTrue(html.contains("Guía de uso") && html.contains("Versión ${AppInfo.VERSION}"))
                    for (n in listOf("1.1", "1.7", "2.1", "2.3", "3.1", "3.5", "3.10", "5.1", "5.4", "5.6")) {
                        assertTrue(html.contains("id=\"$n\"") && html.contains("href=\"#$n\""), "sección $n con su ancla")
                    }
                    assertTrue(html.contains("Próximamente") && html.contains("Productos e inventario") && html.contains("Facturación electrónica (DGII)"))
                    assertTrue(html.contains("id=\"buscar\"") && html.contains("/guia/imprimir#pdf"), "buscador y botón de PDF")
                    assertTrue(r.headers["Content-Security-Policy"].orEmpty().contains("script-src 'self'"))
                }
                val p = client.get("/guia/imprimir")
                assertEquals(HttpStatusCode.OK, p.status)
                val print = p.bodyAsText()
                assertTrue(print.contains("class=\"imprimir\"") && print.contains("id=\"imprimir\"") && print.contains("@page parte-5"))
                assertFalse(print.contains("loading=\"lazy\""), "al imprimir, todas las capturas se cargan")
                assertEquals(HttpStatusCode.OK, client.get("/guia/a/guia.css").status)
                assertTrue(client.get("/guia/a/guia.css").bodyAsText().contains("@page"))
                assertEquals(HttpStatusCode.OK, client.get("/guia/a/guia.js").status)
                assertEquals(HttpStatusCode.NotFound, client.get("/guia/a/no-existe.webp").status)
                assertEquals(HttpStatusCode.NotFound, client.get("/guia/a/indice.txt").status)
                assertEquals(HttpStatusCode.NotFound, client.get("/guia/a/..%2Findice.txt").status)
                // Cada captura que existe se sirve.
                Guia.indice.parts.flatMap { it.sections }.flatMap { it.shots }.mapNotNull { Guia.shotFile(it) }.distinct().forEach {
                    assertEquals(HttpStatusCode.OK, client.get("/guia/a/$it").status, it)
                }
                // La página pública lleva a la guía.
                assertTrue(client.get("/sitio").bodyAsText().contains("href=\"/guia\""))
            }
        } finally {
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
        // Para mirarla en un navegador o sacar el PDF (GUIA_DUMP=carpeta).
        System.getenv("GUIA_DUMP")?.let { dir ->
            val out = File(dir).apply { mkdirs() }
            File(out, "a").mkdirs()
            fun local(h: String) = h.replace("/guia/a/", "a/").replace("/sitio/a/logo.svg", "a/logo.svg").replace("/guia/imprimir#pdf", "imprimir.html#pdf").replace("href=\"/guia\"", "href=\"index.html\"")
            File(out, "index.html").writeText(local(Guia.page(false)))
            File(out, "imprimir.html").writeText(local(Guia.page(true)))
            File(out, "a/logo.svg").writeBytes(Sitio::class.java.getResource("/sitio/logo.svg")!!.readBytes())
            (listOf("guia.css", "guia.js") + Guia.indice.parts.flatMap { it.sections }.flatMap { it.shots }.mapNotNull { Guia.shotFile(it) }).distinct()
                .forEach { f -> Guia.asset(f)?.let { File(out, "a/$f").writeBytes(it.first) } }
        }
    }
}
