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
        private fun file(path: String) = listOf(File("../$path"), File(path)).firstOrNull { it.exists() }

        /**
         * Las plantillas de verdad (las del servidor), leídas del proyecto; null si ese tipo todavía no tiene su archivo.
         * Mientras no esté la lista de verdad del taller, se usa la de prueba (core/src/jvmTest/resources/plantillas-prueba).
         */
        fun templateOrNull(id: String): ProductTemplate? {
            val k = ProductTemplates.kind(id) ?: return null
            val f = file("server/src/main/resources/plantillas/$id.csv") ?: file("core/src/jvmTest/resources/plantillas-prueba/$id.csv") ?: return null
            val (t, problems) = ProductTemplates.parseCsv(id, k.title, f.readText())
            assertEquals(emptyList(), problems)
            return t
        }

        fun template(id: String): ProductTemplate = templateOrNull(id)!!

        /**
         * Un servidor de prueba que da las plantillas como la nube (/v1/plantillas); los tipos sin archivo dan 404.
         * [change] cambia una plantilla antes de darla (por ejemplo, para ponerle fotos); [photo] da las fotos de /v1/plantillas/fotos/.
         */
        fun fakeCloud(change: (ProductTemplate) -> ProductTemplate = { it }, photo: (String) -> ByteArray? = { null }): HttpServer {
            val json = Json { encodeDefaults = true }
            val all = ProductTemplates.kinds.mapNotNull { templateOrNull(it.id) }.map(change)
            return HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/v1/plantillas") { ex ->
                    val path = ex.requestURI.path
                    if (path.startsWith("/v1/plantillas/fotos/")) {
                        val bytes = photo(path.removePrefix("/v1/plantillas/fotos/"))
                        ex.sendResponseHeaders(if (bytes == null) 404 else 200, bytes?.size?.toLong() ?: -1)
                        if (bytes != null) ex.responseBody.use { it.write(bytes) } else ex.close()
                        return@createContext
                    }
                    val id = path.removePrefix("/v1/plantillas").trim('/')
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
    fun dosListasJuntasSinTocarLoQueHay(): Unit = runBlocking {
        val g = graph("catalogo-dos-listas")
        val repo = g.repo
        // Ya tiene la pantalla del iPhone 11 con su precio, y un cable con su código de barras.
        val pantalla = repo.saveProduct(ProductDraft(null, "Pantalla iPhone 11", "", null, null, 150_000, 320_000, 2.0, 0.0, "und", false, true, null, ""))
        // La lista de prueba del taller (con marca) y unos productos de celulares (fijos: no dependen de los archivos de verdad).
        val tallerCsv = File(listOf("../core", "core").first { File(it).exists() }, "src/jvmTest/resources/plantillas-prueba/taller.csv").readText()
        val cel = ProductTemplate("celulares", "Celulares y accesorios", listOf(
            com.vitrinapos.data.TemplateItem("Pantalla iPhone 11", "Repuestos"), com.vitrinapos.data.TemplateItem("Mica de vidrio iPhone 11", "Micas (vidrio templado)", price = 30_000),
            com.vitrinapos.data.TemplateItem("Cable USB a USB-C 1 m", "Cables y adaptadores", price = 25_000),
        ))
        val ts = listOf(cel, ProductTemplates.parseCsv("taller", "Repuestos de taller", tallerCsv).first)
        val lines = ProductTemplates.merge(ts)
        assertEquals(lines.size, lines.map { it.item.name.lowercase() }.toSet().size, "lo que está en las dos listas sale una vez")
        assertTrue(lines.size < ts.sumOf { it.items.size })
        val (toLoad, existing) = ProductTemplates.planLines(lines, repo.db.productQueries.selectActive().executeAsList())
        assertEquals(listOf("Pantalla iPhone 11"), existing.map { it.item.name })
        val kinds = ts.map { ProductTemplates.kind(it.id)!! }
        var last = 0
        val r = repo.importProducts(ProductTemplates.fileName(kinds), ImportPolicy.TEMPLATE, ProductTemplates.toImportItems(toLoad.map { it.item }, true)) { last = it }
        assertEquals(toLoad.size, r.created); assertEquals(toLoad.size, last)
        val db = repo.db.productQueries.selectActive().executeAsList()
        // No se toca ni se repite lo que ya tenía.
        assertEquals(1, db.count { it.name == "Pantalla iPhone 11" })
        assertEquals(320_000, db.first { it.id == pantalla }.price)
        // Las categorías quedan con su nombre de verdad (sin el nombre de la lista), y la herramienta del taller entra.
        val catNames = repo.db.categoryQueries.selectAll().executeAsList().map { it.name }
        assertTrue("Repuestos" in catNames && catNames.none { it.contains(" · ") }, "$catNames")
        assertTrue(db.any { it.name == "Pantalla Samsung A15" })
        // Una sola importación con las dos listas: Poner precios reconoce las dos y se deshace de una vez.
        val log = repo.db.importLogQueries.recent(0).executeAsList().single()
        assertEquals(kinds, ProductTemplates.kindsOfFile(log.fileName.orEmpty()))
        assertEquals(r.created, repo.templateProductIds().size)
        repo.undoImport(r.batch)
        assertEquals(listOf(pantalla), repo.db.productQueries.selectActive().executeAsList().map { it.id })
        g.repo.close()
    }

    @Test
    fun tresMilProductos(): Unit = runBlocking {
        val g = graph("catalogo-3000")
        val repo = g.repo
        val big = ProductTemplate("supermercado", "Supermercado", (1..3_000).map { com.vitrinapos.data.TemplateItem("Producto de prueba $it", "Pasillo ${it % 30}", if (it % 7 == 0) "libra" else "und", if (it % 5 == 0) "exento" else "18", 2_500L + it, brand = "Marca ${it % 50}") })
        val t0 = System.nanoTime()
        val lines = ProductTemplates.merge(listOf(big))
        val (toLoad, _) = ProductTemplates.planLines(lines, repo.db.productQueries.selectActive().executeAsList())
        val steps = mutableListOf<Int>()
        val r = repo.importProducts(ProductTemplates.fileName(listOf(ProductTemplates.kind("supermercado")!!)), ImportPolicy.TEMPLATE, ProductTemplates.toImportItems(toLoad.map { it.item }, true)) { steps += it }
        val ms = (System.nanoTime() - t0) / 1_000_000
        println("3,000 productos agregados en $ms ms (${steps.size} envíos)")
        assertEquals(3_000, r.created)
        assertTrue(steps.size > 1 && steps.last() == 3_000, "con avance: $steps")
        assertEquals(3_000, repo.db.productQueries.selectActive().executeAsList().size)
        assertEquals(30, repo.db.categoryQueries.selectAll().executeAsList().count { it.name.startsWith("Pasillo") })
        // Otra vez: ya están todos y no se repite ninguno.
        val (again, already) = ProductTemplates.planLines(lines, repo.db.productQueries.selectActive().executeAsList())
        assertEquals(0 to 3_000, again.size to already.size)
        assertTrue(ms < 60_000, "tardó $ms ms")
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
    private fun scene(dir: File, name: String, w: Int, h: Int, clickAt: androidx.compose.ui.geometry.Offset? = null, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) { content() }.use { sc ->
            var t = 0L
            repeat(60) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            // Un toque (en dp) y se deja dibujar otra vez: para abrir "¿Vendes algo más?".
            clickAt?.let { at ->
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, at * 2f, timeMillis = t / 1_000_000)
                sc.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, at * 2f, timeMillis = t / 1_000_000 + 60)
                repeat(30) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(40) }
            }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    /** Las capturas de Catálogo listo: un colmado, un negocio de celulares con taller (dos listas), "¿Vendes algo más?", Otro y el celular. */
    @Test
    fun capturasCatalogoListo() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        val http = fakeCloud()
        System.setProperty("vitrina.cloudUrl", "http://127.0.0.1:${http.address.port}")
        try {
            fun business(tag: String, name: String, type: BusinessType, block: (AppGraph) -> Unit) {
                val g = graph("catalogo-shots-$tag")
                runBlocking {
                    g.repo.saveSettings(type.apply(g.repo.settings.value).copy(businessName = name, onboarded = true, currencySymbol = "RD$"))
                    g.repo.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
                }
                block(g)
                g.repo.close()
            }
            fun open(g: AppGraph, app: AppState) { app.repo.currentUser.value = g.repo.db.appUserQueries.selectAll().executeAsList().first(); app.selectTab(Screen.Catalog); app.open(Screen.LoadTemplate()) }
            business("colmado", "Colmado La Esquina", BusinessType.COLMADO) { g ->
                scene(dir, "catalogo-listo-1-colmado-pc", 1440, 900) { App(g) { open(g, it) } }
            }
            business("celulares", "Celulares El Punto", BusinessType.PHONES) { g ->
                scene(dir, "catalogo-listo-2-celulares-y-taller-pc", 1440, 900) { App(g) { open(g, it) } }
                scene(dir, "catalogo-listo-4-celulares-y-taller-celular", 412, 900) { App(g) { open(g, it) } }
            }
            business("otro", "Variedades Mary", BusinessType.OTHER) { g ->
                scene(dir, "catalogo-listo-5-otro-que-vendes-pc", 1440, 900) { App(g) { open(g, it) } }
                scene(dir, "catalogo-listo-6-otro-que-vendes-celular", 412, 900) { App(g) { open(g, it) } }
            }
        } finally {
            http.stop(0); System.clearProperty("vitrina.cloudUrl")
        }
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
