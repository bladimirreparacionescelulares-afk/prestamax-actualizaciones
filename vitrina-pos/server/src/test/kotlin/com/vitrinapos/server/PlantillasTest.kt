package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.Sheets
import com.vitrinapos.data.TemplateList
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Plantillas de productos: los archivos están bien, la app las baja, y la página /sitio/plantillas las ofrece. */
class PlantillasTest {
    @Test
    fun archivosValidos() {
        val counts = LinkedHashMap<String, Int>()
        for (k in ProductTemplates.kinds) {
            // Los tipos nuevos pueden no tener su lista todavía (no salen en ningún lado: ver unTipoSinArchivoNoSale).
            val text = Plantillas::class.java.getResource("/plantillas/${k.id}.csv")?.readText() ?: continue
            assertTrue(text.lines().take(4).any { it.contains("precios de referencia, revisar") }, "${k.id}: lleva el aviso de revisar precios")
            val (t, problems) = ProductTemplates.parseCsv(k.id, k.title, text)
            assertEquals(emptyList(), problems, "${k.id} sin problemas")
            assertTrue(t.items.all { it.category.isNotBlank() && it.tax in ProductTemplates.TAXES && (it.price ?: 0) >= 0 })
            assertEquals(t.items.size, t.items.map { it.name.lowercase() }.toSet().size, "${k.id}: sin nombres repetidos")
            assertTrue(t.items.filter { it.code.isNotEmpty() }.all { ProductTemplates.validBarcode(it.code) })
            counts[k.id] = t.items.size
        }
        println("Productos por plantilla: $counts")
        assertTrue(counts.getValue("colmado") >= 450 && counts.getValue("ferreteria") >= 350 && counts.getValue("farmacia") >= 250 && counts.getValue("celulares") >= 180, "$counts")
        // Lo básico va exento; las medicinas también.
        val colmado = Plantillas.template("colmado")!!
        for (n in listOf("Arroz selecto (libra)", "Huevos (cartón de 30)", "Habichuelas rojas La Famosa 15 oz", "Plátano verde (unidad)")) assertEquals("exento", colmado.items.first { it.name == n }.tax, n)
        assertEquals("16", colmado.items.first { it.name == "Café Santo Domingo 1 lb" }.tax)
        assertEquals("exento", Plantillas.template("farmacia")!!.items.first { it.name.startsWith("Acetaminofén 500 mg") }.tax)
        // Los servicios del taller van como servicio (sin existencia).
        assertTrue(Plantillas.template("celulares")!!.items.filter { it.category == "Servicios de reparación" }.all { it.unit == "servicio" })
    }

    @Test
    fun fotosDeLasPlantillas() {
        // Columna opcional "foto" (al final): {tipo}/{slug}.webp dentro de plantillas/fotos/ (de Open Food Facts).
        // Las de la app (junto a colmado.csv): las de prueba de los tests viven aparte, en otra carpeta del classpath.
        val dir = File(File(Plantillas::class.java.getResource("/plantillas/colmado.csv")!!.toURI()).parentFile, "fotos")
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        assertTrue(files.all { it.extension == "webp" || it.name == "CREDITOS.txt" }, "en fotos/ solo hay webp: ${files.filter { it.extension != "webp" && it.name != "CREDITOS.txt" }}")
        files.filter { it.extension == "webp" }.forEach { assertTrue(it.length() in 1..40 * 1024, "${it.name} pesa ${it.length()} bytes") }
        var used = 0
        for (k in ProductTemplates.kinds) {
            val text = Plantillas::class.java.getResource("/plantillas/${k.id}.csv")?.readText() ?: continue
            val rows = Sheets.readText(text.removePrefix("﻿").lines().filter { it.isNotBlank() && !it.trimStart().startsWith("#") }.joinToString("\n"), ',')
            val col = rows.first().indexOfFirst { it.trim() == "foto" }
            if (col < 0) continue
            assertEquals(rows.first().size - 1, col, "${k.id}: foto va al final")
            for (r in rows.drop(1)) {
                val foto = r.getOrNull(col)?.trim().orEmpty()
                if (foto.isEmpty()) continue
                assertTrue(Regex("[a-z]+/[a-z0-9-]+\\.webp").matches(foto), "${k.id}: foto con nombre raro: $foto")
                assertTrue(File(dir, foto).isFile, "${k.id}: no existe la foto $foto (${r.firstOrNull()})")
                used++
            }
        }
        assertTrue(used > 0, "alguna plantilla trae fotos")
        assertTrue(Plantillas::class.java.getResource("/plantillas/fotos/CREDITOS.txt")!!.readText().contains("CC BY-SA"))
    }

    @Test
    fun revisionDeUnaPlantillaMala() {
        val bad = "﻿# precios de referencia, revisar\nnombre,categoria,unidad,itbis,precio,codigo\nArroz,Víveres,und,exento,40,\narroz,Víveres,und,exento,40,\nJabón,,und,18,-5,7460000000001\nCloro,Limpieza,cubeta,12,,\n\"Salsa, grande\",Condimentos,und,18,45,4006381333931\n"
        val (t, problems) = ProductTemplates.parseCsv("x", "Prueba", bad)
        assertEquals(5, t.items.size)
        assertEquals("Salsa, grande", t.items.last().name)
        assertTrue(problems.any { it.contains("Nombre repetido") })
        assertTrue(problems.any { it.contains("sin categoría") })
        assertTrue(problems.any { it.contains("precio negativo") })
        assertTrue(problems.any { it.contains("no es un código de barras válido") })
        assertTrue(problems.any { it.contains("ITBIS no válido") } && problems.any { it.contains("unidad no válida") })
        assertFalse(problems.any { it.contains("Salsa") }, "4006381333931 es un EAN-13 válido")
    }

    @Test
    fun laAppLasBajaYLaPaginaLasOfrece() = testApplication {
        application {
            install(ContentNegotiation) { json(Json(Op.json) { explicitNulls = false }) }
            routing { plantillasRoutes() }
        }
        val json = Json { ignoreUnknownKeys = true }
        val list = json.decodeFromString(TemplateList.serializer(), client.get("/v1/plantillas").bodyAsText())
        val withFile = ProductTemplates.kinds.map { it.id }.filter { Plantillas::class.java.getResource("/plantillas/$it.csv") != null }
        assertEquals(withFile, list.templates.map { it.id })
        val t = json.decodeFromString(ProductTemplate.serializer(), client.get("/v1/plantillas/ferreteria").bodyAsText())
        assertEquals(list.templates.first { it.id == "ferreteria" }.count, t.items.size)
        assertEquals(HttpStatusCode.NotFound, client.get("/v1/plantillas/otra").status)
        // "Bajar Excel": la misma lista, con las columnas que reconoce Importar productos.
        val x = client.get("/sitio/plantillas/colmado.xlsx")
        assertTrue(x.headers["Content-Disposition"]!!.contains("plantilla-colmado.xlsx"))
        val rows = Sheets.read("p.xlsx", x.readRawBytes())
        assertEquals(listOf("Código", "Nombre", "Categoría", "Unidad", "ITBIS", "Precio"), rows[0])
        assertEquals(Plantillas.template("colmado")!!.items.size + 1, rows.size)
        assertEquals(HttpStatusCode.NotFound, client.get("/sitio/plantillas/otra.xlsx").status)

        val page = assertNotNull(Sitio.page("plantillas", "https://api.ejemplo.com"))
        assertFalse(page.contains("{{") || page.contains("<!--TARJETAS-->"))
        assertTrue(page.contains("Empieza con tus productos ya listos") && page.contains("¿Tu negocio no está?") && page.contains("Escanear y crear"))
        for (k in ProductTemplates.kinds.filter { it.id in withFile }) {
            assertTrue(page.contains("href=\"/sitio?plantilla=${k.id}#empezar\">Abrir en Vitrina"), k.id)
            assertTrue(page.contains("href=\"/sitio/plantillas/${k.id}.xlsx\" download>Bajar Excel"), k.id)
        }
        assertTrue(page.contains("<a href=\"/sitio/plantillas\" class=\"on\">Plantillas</a>"))
        assertTrue(Sitio.page("")!!.contains("<a href=\"/sitio/plantillas\">Plantillas</a>"), "en el menú de la portada")
        assertTrue(Sitio::class.java.getResource("/sitio/sitio.js")!!.readText().contains("plantilla="))

        // Captura (con PLANTILLAS_SHOTS=carpeta): la página en la computadora y en el celular.
        System.getenv("PLANTILLAS_SHOTS")?.let { dir -> shots(File(dir), page) }
    }

    @Test
    fun fotosDeLasListas() = testApplication {
        application {
            install(ContentNegotiation) { json(Json(Op.json) { explicitNulls = false }) }
            routing { plantillasRoutes() }
        }
        // La foto de prueba (src/test/resources/plantillas/fotos/prueba/leche.webp), con su tipo y guardada mucho tiempo.
        val ok = client.get("/v1/plantillas/fotos/prueba/leche.webp")
        assertEquals(HttpStatusCode.OK, ok.status)
        assertEquals("image/webp", ok.headers["Content-Type"])
        assertTrue(ok.headers["Cache-Control"]!!.contains("max-age=2592000"))
        val bytes = ok.readRawBytes()
        assertEquals("RIFF", String(bytes.copyOfRange(0, 4)))
        assertEquals("image/png", client.get("/v1/plantillas/fotos/prueba/leche.png").headers["Content-Type"])
        // Lo que no existe y lo que no se permite: subir de carpeta, otras extensiones, mayúsculas raras, barras codificadas.
        for (bad in listOf("/v1/plantillas/fotos/prueba/nada.webp", "/v1/plantillas/fotos/prueba/..%2F..%2Fcolmado.csv", "/v1/plantillas/fotos/..%2Fplantillas/colmado.csv",
            "/v1/plantillas/fotos/prueba/leche.svg", "/v1/plantillas/fotos/prueba/..webp", "/v1/plantillas/fotos/prueba/%2E%2E%2Fcolmado.csv",
            "/v1/plantillas/fotos/prueba/leche.webp%00.csv", "/v1/plantillas/fotos/../../plantillas/colmado.csv", "/v1/plantillas/fotos/prueba/..%5C..%5Ccolmado.csv")) {
            val r = client.get(bad)
            assertEquals(HttpStatusCode.NotFound, r.status, bad)
            assertFalse(r.bodyAsText().contains("nombre,categoria"), bad)
        }
        // La regla sola: nunca pide un archivo fuera de /plantillas/fotos/.
        val asked = mutableListOf<String>()
        val read: (String) -> ByteArray? = { asked += it; null }
        for ((t, a) in listOf("prueba" to "../colmado.csv", "../x" to "a.webp", "prueba" to "a/../../b.webp", "prueba" to "..", "Prueba" to "a.webp", "prueba" to "a.exe", "prueba" to ".a.webp"))
            assertEquals(null, Plantillas.photo(t, a, read), "$t/$a")
        assertEquals(emptyList(), asked)
        Plantillas.photo("colmado", "leche-rica-entera-1-l.webp", read)
        assertEquals(listOf("/plantillas/fotos/colmado/leche-rica-entera-1-l.webp"), asked)
    }

    @Test
    fun unTipoSinArchivoNoSale() {
        // Solo hay colmado (la de verdad) y la lista de prueba del taller (con marca); los demás tipos no tienen archivo.
        val fixture = listOf(File("../core/src/jvmTest/resources/plantillas-prueba/taller.csv"), File("core/src/jvmTest/resources/plantillas-prueba/taller.csv")).first { it.exists() }
        val loaded = Plantillas.load { id ->
            when (id) {
                "colmado" -> Plantillas::class.java.getResource("/plantillas/colmado.csv")!!.readText()
                "taller" -> fixture.readText()
                "farmacia" -> "nombre,categoria\n" // sin productos: tampoco sale
                else -> null
            }
        }
        assertEquals(setOf("colmado", "taller"), loaded.keys)
        assertEquals(listOf("colmado", "taller"), Plantillas.list(loaded).templates.map { it.id })
        assertEquals("Genérica", loaded.getValue("taller").items.first().brand)
        val cards = Plantillas.cardsHtml(loaded)
        assertTrue(cards.contains("plantilla=taller#empezar") && cards.contains("Repuestos de taller") && cards.contains("🔧"))
        assertFalse(cards.contains("supermercado") || cards.contains("farmacia"))
        assertEquals(2, Regex("class=\"tcard\"").findAll(cards).count())
    }

    private fun shots(out: File, page: String) {
        out.mkdirs()
        val dir = kotlin.io.path.createTempDirectory("plantillas-web").toFile()
        File(dir, "a").mkdirs()
        File(dir, "index.html").writeText(page.replace("/sitio/a/", "a/").replace(Regex("\\?v=[0-9.]+"), ""))
        for (f in listOf("sitio.css", "sitio.js", "logo.svg")) File(dir, "a/$f").writeBytes(Sitio::class.java.getResource("/sitio/$f")!!.readBytes())
        val script = File(dir, "capturar.cjs").apply {
            writeText("""
                const { chromium } = require('playwright');
                (async () => {
                  const [url, ...shots] = process.argv.slice(2);
                  const b = await chromium.launch({ executablePath: '/usr/bin/google-chrome' });
                  for (const s of shots) {
                    const [w, file] = s.split('=');
                    const p = await b.newPage({ viewport: { width: +w, height: 900 } });
                    await p.goto(url); await p.waitForTimeout(300);
                    await p.screenshot({ path: file, fullPage: true });
                  }
                  await b.close();
                })().catch(e => { console.error(e); process.exit(1); });
            """.trimIndent())
        }
        val pb = ProcessBuilder("node", script.path, File(dir, "index.html").toURI().toString(),
            "1280=" + File(out, "plantillas-5-pagina-web-pc.png").path, "412=" + File(out, "plantillas-5-pagina-web-celular.png").path).redirectErrorStream(true)
        pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
        val pr = pb.start()
        val text = pr.inputStream.bufferedReader().readText()
        pr.waitFor()
        if (text.isNotBlank()) println(text)
    }
}
