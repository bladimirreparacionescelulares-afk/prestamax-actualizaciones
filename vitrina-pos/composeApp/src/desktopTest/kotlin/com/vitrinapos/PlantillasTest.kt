package com.vitrinapos

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import com.sun.net.httpserver.HttpServer
import com.vitrinapos.data.AppGraph
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.PriceChange
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.TemplateList
import com.vitrinapos.platform.DesktopPlatform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Plantillas de productos: cargar sin tocar lo que ya hay, deshacer, Poner precios; y las capturas de los cuadros 3 y 4. */
class PlantillasTest {
    companion object {
        /** Las plantillas de verdad (las del servidor), leídas del proyecto. */
        fun template(id: String): ProductTemplate {
            val k = ProductTemplates.kind(id)!!
            val f = listOf(File("../server/src/main/resources/plantillas/$id.csv"), File("server/src/main/resources/plantillas/$id.csv")).first { it.exists() }
            val (t, problems) = ProductTemplates.parseCsv(id, k.title, f.readText())
            assertEquals(emptyList(), problems)
            return t
        }

        /** Un servidor de prueba que da las plantillas como la nube (/v1/plantillas). */
        fun fakeCloud(): HttpServer {
            val json = Json { encodeDefaults = true }
            val all = ProductTemplates.kinds.map { template(it.id) }
            return HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/v1/plantillas") { ex ->
                    val id = ex.requestURI.path.removePrefix("/v1/plantillas").trim('/')
                    val body = (if (id.isEmpty()) json.encodeToString(TemplateList.serializer(), TemplateList(all.map(ProductTemplates::summary)))
                        else all.firstOrNull { it.id == id }?.let { json.encodeToString(ProductTemplate.serializer(), it) }).orEmpty().toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(if (body.isEmpty()) 404 else 200, if (body.isEmpty()) -1 else body.size.toLong())
                    if (body.isNotEmpty()) ex.responseBody.use { it.write(body) } else ex.close()
                }
                start()
            }
        }
    }

    private fun graph(name: String): AppGraph {
        System.setProperty("vitrina.dataDir", Files.createTempDirectory(name).toString())
        return AppGraph(DesktopPlatform())
    }

    private suspend fun load(repo: Repository, id: String, withPrices: Boolean, cats: Set<String>? = null): Repository.ImportResult {
        val t = template(id)
        val chosen = t.items.filter { cats == null || it.category in cats }
        val (toLoad, _) = ProductTemplates.plan(chosen, repo.db.productQueries.selectActive().executeAsList())
        return repo.importProducts(ProductTemplates.fileName(ProductTemplates.kind(id)!!), ImportPolicy.TEMPLATE, ProductTemplates.toImportItems(toLoad, withPrices))
    }

    @Test
    fun cargarSinTocarLoQueHayYDeshacer(): Unit = runBlocking {
        val g = graph("plantilla-cargar")
        val repo = g.repo
        // Lo que ya tiene el negocio: el arroz con su precio (mismo nombre) y una Presidente con su código de barras.
        val arroz = repo.saveProduct(ProductDraft(null, "Arroz selecto 5 lb", "", null, null, 18_000, 23_500, 10.0, 0.0, "und", false, true, null, ""))
        val t = template("colmado")
        val viveres = setOf("Víveres y granos", "Recargas y servicios")
        val (toLoad, existing) = ProductTemplates.plan(t.items.filter { it.category in viveres }, repo.db.productQueries.selectActive().executeAsList())
        assertEquals(listOf("Arroz selecto 5 lb"), existing.map { it.name })
        val r = load(repo, "colmado", withPrices = false, cats = viveres)
        assertEquals(toLoad.size, r.created)
        val db = repo.db.productQueries.selectActive().executeAsList()
        // No se toca: el arroz sigue con su precio y no se repite.
        assertEquals(1, db.count { it.name == "Arroz selecto 5 lb" })
        assertEquals(23_500, db.first { it.id == arroz }.price)
        // Sin precio: entran en 0, con su categoría, unidad, ITBIS y código interno (no se inventan códigos de barras).
        val libra = db.first { it.name == "Arroz selecto (libra)" }
        assertEquals(0, libra.price); assertEquals("lb", libra.unit); assertEquals(0L, libra.taxable)
        assertTrue(libra.code.startsWith("200") && libra.code.length == 13, libra.code)
        assertEquals("Víveres y granos", repo.db.categoryQueries.selectAll().executeAsList().first { it.id == libra.categoryId }.name)
        assertEquals(1L, db.first { it.name == "Espaguetis Princesa 1 lb" }.taxable)
        // El servicio no lleva existencia.
        val delivery = db.first { it.name == "Delivery (servicio)" }
        assertEquals(0L, delivery.trackStock); assertEquals(1L, delivery.isService)
        // La importación queda anotada como plantilla y Poner precios la reconoce.
        assertEquals(r.created, repo.templateProductIds().size)
        assertTrue(repo.db.importLogQueries.recent(0).executeAsList().single().fileName == "Plantilla: Colmado y minimarket")
        // Cargar otra vez: todo ya existe y nada se repite.
        val again = load(repo, "colmado", withPrices = true, cats = viveres)
        assertEquals(0, again.created)
        assertEquals(db.size, repo.db.productQueries.selectActive().executeAsList().size)
        // Deshacer: se quitan los cargados; el arroz del negocio se queda.
        repo.undoImport(r.batch)
        val after = repo.db.productQueries.selectActive().executeAsList()
        assertEquals(listOf(arroz), after.map { it.id })
        assertEquals(emptySet(), repo.templateProductIds())
        g.repo.close()
    }

    @Test
    fun ponerPrecios(): Unit = runBlocking {
        val g = graph("plantilla-precios")
        val repo = g.repo
        load(repo, "colmado", withPrices = true, cats = setOf("Cervezas y licores"))
        val ids = repo.templateProductIds()
        fun rows() = repo.db.productQueries.selectActive().executeAsList().filter { it.id in ids }
        val start = rows()
        // Con precio sugerido: se puede vender ya, pero todavía no es "tu precio".
        assertEquals(0 to start.size, ProductTemplates.progress(start))
        val presidente = start.first { it.name == "Cerveza Presidente pequeña" }
        assertEquals(15_000, presidente.price)
        assertEquals(15_000, ProductTemplates.suggested(presidente, emptyMap()))
        // Escribe 165 en la Presidente y acepta el sugerido del Brugal.
        val brugal = start.first { it.name == "Ron Brugal Añejo 700 ml" }
        assertEquals(2, repo.setPrices(listOf(PriceChange(presidente.id, 16_500), PriceChange(brugal.id, brugal.price), PriceChange(start.last().id, 0))))
        val now = rows()
        assertEquals(2 to start.size, ProductTemplates.progress(now))
        assertEquals(16_500, now.first { it.id == presidente.id }.price)
        assertTrue(ProductTemplates.hasOwnPrice(now.first { it.id == brugal.id }))
        // Sin precio sugerido de la plantilla: el sugerido sale de la lista (por el nombre).
        val sug = ProductTemplates.suggestions(listOf(template("colmado")))
        assertEquals(65_000, ProductTemplates.suggested(now.first { it.id == brugal.id }.copy(price = 0, updatedAt = 0), sug))
        // Muchos precios van en varios envíos.
        val many = rows().map { PriceChange(it.id, it.price + 100) }
        assertEquals(many.size, repo.setPrices(many))
        assertEquals(start.size to start.size, ProductTemplates.progress(rows()))
        g.repo.close()
    }

    // ---------------- Capturas: cuadros 3 y 4 ----------------

    @OptIn(ExperimentalComposeUiApi::class)
    private fun scene(dir: File, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t); t += 50_000_000L; Thread.sleep(40) }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val http = fakeCloud()
        System.setProperty("vitrina.cloudUrl", "http://127.0.0.1:${http.address.port}")
        try {
            val g = graph("plantilla-shots")
            val repo = g.repo
            runBlocking {
                repo.saveSettings(repo.settings.value.copy(businessName = "Colmado La Esquina", businessType = BusinessType.COLMADO.name, onboarded = true, modTaller = false, currencySymbol = "RD$"))
                repo.saveUser(null, "Ana", "2468", Roles.ADMIN, true)
                repo.currentUser.value = repo.db.appUserQueries.selectAll().executeAsList().first()
            }
            fun user(app: AppState) { app.repo.currentUser.value = app.repo.db.appUserQueries.selectAll().executeAsList().first() }
            scene(dir, "plantillas-3-cargar-pc", 1440, 900) { App(g) { app -> user(app); app.selectTab(Screen.Catalog); app.open(Screen.LoadTemplate()) } }
            scene(dir, "plantillas-3-cargar-celular", 412, 900) { App(g) { app -> user(app); app.selectTab(Screen.Catalog); app.open(Screen.LoadTemplate()) } }
            scene(dir, "plantillas-0-inicio-vacio-celular", 412, 900) { App(g) { app -> user(app); app.selectTab(Screen.Home) } }
            // Ya cargados (con precio sugerido) y algunos con el precio del dueño.
            runBlocking {
                load(repo, "colmado", withPrices = true)
                val rows = repo.db.productQueries.selectActive().executeAsList()
                val mine = rows.filter { it.name.startsWith("Cerveza Presidente grande") || it.name.startsWith("Ron Brugal") } +
                    rows.filter { (catOf(repo, it.categoryId) ?: "") in setOf("Víveres y granos", "Frutas y vegetales", "Lácteos y huevos", "Embutidos (por libra)", "Carnes y pollo", "Aceites y condimentos", "Enlatados", "Desayuno y café", "Galletas, dulces y picaderas", "Bebidas y refrescos") }
                repo.setPrices(mine.map { PriceChange(it.id, it.price) })
            }
            scene(dir, "plantillas-4-poner-precios-celular", 412, 900) { App(g) { app -> user(app); app.selectTab(Screen.Catalog); app.open(Screen.SetPrices) } }
            scene(dir, "plantillas-4-poner-precios-pc", 1440, 900) { App(g) { app -> user(app); app.selectTab(Screen.Catalog); app.open(Screen.SetPrices) } }
            scene(dir, "plantillas-importaciones-pc", 1280, 800) { App(g) { app -> user(app); app.selectTab(Screen.Catalog); app.open(Screen.ImportProducts) } }
            g.repo.close()
        } finally {
            http.stop(0); System.clearProperty("vitrina.cloudUrl")
        }
    }

    private fun catOf(repo: Repository, id: Long?) = repo.db.categoryQueries.selectAll().executeAsList().firstOrNull { it.id == id }?.name
}
