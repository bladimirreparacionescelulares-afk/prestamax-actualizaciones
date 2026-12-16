package com.vitrinapos

import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.MoveType
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.ProductPhoto
import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.ReadyCatalog
import com.vitrinapos.data.ReadyCatalog.Edit
import com.vitrinapos.data.ReadyCatalog.PriceMode
import com.vitrinapos.data.Repository
import com.vitrinapos.data.TemplateItem
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Catálogo listo (2.ª versión): el precio de cada fila (sugerido, desde el costo + %, lo escrito gana), qué ya está en el
 * catálogo, qué impide pasar, y que lo pasado queda listo para vender (con su costo, existencia y foto, sin nada pendiente).
 */
class CatalogoListoPasarTest {
    private fun repo(): Repository = Repository(ServerLikePlatform(Files.createTempDirectory("catalogo-pasar").toFile()))

    private fun draft(name: String, code: String = "", cost: Long = 0, price: Long = 10_000) =
        ProductDraft(null, name, code, null, null, cost, price, 0.0, 0.0, "und", true, true, null, "")

    private val leche = TemplateItem("Leche Rica entera 1 L", "Lácteos y huevos", price = 11_000, photo = "colmado/leche-rica-entera-1-l.webp")
    private val queso = TemplateItem("Queso de freír (libra)", "Lácteos y huevos", unit = "libra", tax = "exento", price = 19_000)
    private val refresco = TemplateItem("Refresco de cola 2 L", "Bebidas y refrescos")
    private val agua = TemplateItem("Agua Planeta Azul 20 oz", "Bebidas y refrescos", price = 2_500, code = "7460000000017")
    private val delivery = TemplateItem("Delivery", "Servicios", unit = "servicio", price = 5_000)
    private fun lines() = ProductTemplates.merge(listOf(ProductTemplate("colmado", "Colmado y minimarket", listOf(leche, queso, refresco, agua, delivery))))
    private fun line(name: String) = lines().first { it.item.name == name }

    @Test
    fun precioDeCadaFila() {
        // Sugerido: el de la lista, en gris (no lo escribió el dueño); sin sugerido, nada.
        assertEquals(ReadyCatalog.Price(11_000, false), ReadyCatalog.price(leche, null, PriceMode.SUGGESTED, 25))
        assertEquals(ReadyCatalog.Price(null, false), ReadyCatalog.price(refresco, null, PriceMode.SUGGESTED, 25))
        // Desde mi costo + 25 %: 88 → 110; 240 → 300; redondeado a pesos fáciles de cobrar; sin costo, el sugerido.
        assertEquals(ReadyCatalog.Price(11_000, false), ReadyCatalog.price(leche, Edit(cost = "88"), PriceMode.COST_PLUS, 25))
        assertEquals(30_000L, ReadyCatalog.fromCost(24_000, 25))
        assertEquals(ReadyCatalog.Price(13_000, false), ReadyCatalog.price(refresco, Edit(cost = "103.50"), PriceMode.COST_PLUS, 25), "129.38 sube a 130")
        assertEquals(1_300L, ReadyCatalog.fromCost(1_000, 25), "12.50 sube a 13")
        assertEquals(65_000L, ReadyCatalog.fromCost(52_000, 25))
        assertEquals(ReadyCatalog.Price(19_000, false), ReadyCatalog.price(queso, null, PriceMode.COST_PLUS, 25))
        assertEquals(ReadyCatalog.Price(19_000, false), ReadyCatalog.price(queso, Edit(cost = "150"), PriceMode.COST_PLUS, 25, costAllowed = false), "sin permiso de costo no cuenta")
        // Lo pongo yo: solo lo escrito.
        assertEquals(ReadyCatalog.Price(null, false), ReadyCatalog.price(leche, null, PriceMode.MANUAL, 25))
        // Lo que se escribe en la fila siempre gana, en cualquier modo.
        for (m in PriceMode.entries) assertEquals(ReadyCatalog.Price(12_500, true), ReadyCatalog.price(leche, Edit(cost = "88", price = "125"), m, 25), m.name)
        // La ganancia es sobre el costo (como el "+ 25 %").
        assertEquals(25, ReadyCatalog.gainPct(8_800, 11_000))
        assertEquals(-10, ReadyCatalog.gainPct(10_000, 9_000))
        assertNull(ReadyCatalog.gainPct(null, 11_000))
    }

    @Test
    fun yaLoTienesPorNombreOCodigo(): Unit = runBlocking {
        val r = repo()
        // El mismo nombre con otras mayúsculas, tildes y espacios; y el agua por su código de barras con otro nombre.
        val q = r.saveProduct(draft("  queso de FREIR   (libra) "))
        val a = r.saveProduct(draft("Agua 20 onzas", code = "7460000000017", price = 3_000))
        val products = r.db.productQueries.selectActive().executeAsList()
        val owned = ReadyCatalog.owned(lines(), products)
        assertEquals(setOf(ReadyCatalog.key(line("Queso de freír (libra)")), ReadyCatalog.key(line("Agua Planeta Azul 20 oz"))), owned.keys)
        assertEquals(q, owned.getValue(ReadyCatalog.key(line("Queso de freír (libra)"))).id)
        assertEquals(a, owned.getValue(ReadyCatalog.key(line("Agua Planeta Azul 20 oz"))).id)
        // Uno borrado ya no cuenta.
        r.deleteProduct(q)
        assertEquals(1, ReadyCatalog.owned(lines(), r.db.productQueries.selectActive().executeAsList()).size)
        r.close()
    }

    @Test
    fun loQueImpidePasar(): Unit = runBlocking {
        val r = repo()
        r.saveProduct(draft("Galletas Club Social", code = "7460000000024"))
        val products = r.db.productQueries.selectActive().executeAsList()
        val marked = listOf(line("Leche Rica entera 1 L"), line("Refresco de cola 2 L"), line("Delivery"))
        // El refresco no tiene precio: no se puede pasar hasta ponérselo o desmarcarlo.
        var c = ReadyCatalog.check(marked, emptyMap(), PriceMode.SUGGESTED, 25, products)
        assertEquals(listOf(3, 2, 1, 0), listOf(c.marked, c.withPrice, c.noPrice, c.withCode))
        assertFalse(c.canPass)
        val edits = mutableMapOf(ReadyCatalog.key(line("Refresco de cola 2 L")) to Edit(price = "95"))
        c = ReadyCatalog.check(marked, edits, PriceMode.SUGGESTED, 25, products)
        assertTrue(c.canPass, "${c.problems}")
        // Con "Lo pongo yo", la leche (que solo tenía sugerido) pasa a faltar.
        assertEquals(2, ReadyCatalog.check(marked, edits, PriceMode.MANUAL, 25, products).noPrice)
        // Un código que ya es de otro producto, o el mismo código en dos filas, no deja pasar.
        edits[ReadyCatalog.key(line("Leche Rica entera 1 L"))] = Edit(code = "7460000000024")
        c = ReadyCatalog.check(marked, edits, PriceMode.SUGGESTED, 25, products)
        assertEquals(listOf("El código 7460000000024 ya es de Galletas Club Social"), c.problems)
        edits[ReadyCatalog.key(line("Leche Rica entera 1 L"))] = Edit(code = "7460123000016")
        edits[ReadyCatalog.key(line("Refresco de cola 2 L"))] = Edit(code = "7460123000016", price = "95")
        assertTrue(ReadyCatalog.check(marked, edits, PriceMode.SUGGESTED, 25, products).problems.single().contains("está en"))
        // Una existencia que no es un número.
        edits[ReadyCatalog.key(line("Refresco de cola 2 L"))] = Edit(price = "95", stock = "-3")
        assertEquals(listOf("Revisa la existencia de Refresco de cola 2 L"), ReadyCatalog.check(marked, edits, PriceMode.SUGGESTED, 25, products).problems)
        // Nada marcado: tampoco.
        assertFalse(ReadyCatalog.check(emptyList(), edits, PriceMode.SUGGESTED, 25, products).canPass)
        r.close()
    }

    @Test
    fun pasarQuedaListoParaVenderSinPendientes(): Unit = runBlocking {
        val r = repo()
        val marked = listOf(line("Leche Rica entera 1 L"), line("Queso de freír (libra)"), line("Refresco de cola 2 L"), line("Agua Planeta Azul 20 oz"), line("Delivery"))
        val edits = mapOf(
            ReadyCatalog.key(line("Leche Rica entera 1 L")) to Edit(code = "7460123000016", cost = "88", price = "110", stock = "24"),
            ReadyCatalog.key(line("Queso de freír (libra)")) to Edit(cost = "150", stock = "4.5"),
            ReadyCatalog.key(line("Refresco de cola 2 L")) to Edit(cost = "95"),
            ReadyCatalog.key(line("Delivery")) to Edit(stock = "3"),
        )
        val items = ReadyCatalog.toImportItems(marked, edits, PriceMode.COST_PLUS, 25)
        val kinds = listOf(ProductTemplates.kind("colmado")!!)
        val res = r.importProducts(ReadyCatalog.fileName(kinds), ImportPolicy.TEMPLATE, items)
        assertEquals(5, res.created)
        val db = r.db.productQueries.selectActive().executeAsList().associateBy { it.name }
        val l = db.getValue("Leche Rica entera 1 L")
        assertEquals(listOf("7460123000016", 8_800L, 11_000L, 24.0), listOf(l.code, l.cost, l.price, l.stock))
        val q = db.getValue("Queso de freír (libra)")
        assertEquals(listOf(15_000L, 19_000L, 4.5, "lb", 0L), listOf(q.cost, q.price, q.stock, q.unit, q.taxable), "costo + 25 % = 187.50 → 190; exento")
        assertEquals(12_000L, db.getValue("Refresco de cola 2 L").price, "95 + 25 % = 118.75 → 120")
        assertEquals("7460000000017", db.getValue("Agua Planeta Azul 20 oz").code, "el código de la lista")
        assertEquals(2_500L, db.getValue("Agua Planeta Azul 20 oz").price)
        val d = db.getValue("Delivery")
        assertEquals(listOf(0L, 1L, 0.0), listOf(d.trackStock, d.isService, d.stock), "un servicio no lleva existencia")
        // De la base (la lista en memoria se refresca aparte y en una máquina lenta puede no haber llegado).
        assertEquals("Lácteos y huevos", r.db.categoryQueries.selectAll().executeAsList().first { it.id == l.categoryId }.name)
        // La existencia inicial queda como en el resto de la app: un movimiento de "Stock inicial".
        val moves = r.db.stockMoveQueries.selectRecent(100).executeAsList()
        assertEquals(listOf(24.0, 4.5), moves.filter { it.type == MoveType.INITIAL }.sortedByDescending { it.qty }.map { it.qty })
        // Nada queda pendiente: Poner precios no los cuenta (no son de una "Plantilla:") y todos tienen precio.
        assertEquals(emptySet(), r.templateProductIds())
        assertTrue(db.values.all { it.price > 0 })
        assertEquals("Catálogo listo: Colmado y minimarket", r.db.importLogQueries.recent(0).executeAsList().single().fileName)
        // Ahora salen como "Ya lo tienes".
        assertEquals(5, ReadyCatalog.owned(lines(), db.values.toList()).size)
        // La foto de la lista: solo a los que no tienen; la del dueño no se cambia.
        r.saveProduct(draft("Con foto").copy(imagePath = "mia.jpg"))
        val conFoto = r.db.productQueries.selectActive().executeAsList().first { it.name == "Con foto" }
        assertEquals(1, r.setProductPhotos(listOf(ProductPhoto(l.id, "p_1.jpg"), ProductPhoto(conFoto.id, "otra.jpg"), ProductPhoto(l.id, "p_2.jpg"))))
        val after = r.db.productQueries.selectActive().executeAsList().associateBy { it.name }
        assertEquals("p_1.jpg", after.getValue("Leche Rica entera 1 L").imagePath)
        assertEquals("mia.jpg", after.getValue("Con foto").imagePath)
        assertEquals(l.updatedAt, after.getValue("Leche Rica entera 1 L").updatedAt)
        // Deshacer: se van los pasados.
        r.undoImport(res.batch)
        assertEquals(listOf("Con foto"), r.db.productQueries.selectActive().executeAsList().map { it.name })
        r.close()
    }

    @Test
    fun borradorYFotos() {
        val d = ReadyCatalog.Draft(listOf("colmado|leche"), mapOf("colmado|leche" to Edit(code = "746", price = "110")), PriceMode.COST_PLUS.name, 30)
        val back = ReadyCatalog.decode(ReadyCatalog.encode(d))
        assertEquals(d, back)
        assertEquals(PriceMode.COST_PLUS, back.priceMode())
        assertEquals(ReadyCatalog.Draft(), ReadyCatalog.decode("no es json"))
        assertEquals(ReadyCatalog.Draft(), ReadyCatalog.decode(null))
        assertEquals("catalogoListo.borrador.local", ReadyCatalog.draftKey(""))
        // Las fotos: una carpeta y un nombre sencillo; nada de subir de carpeta.
        assertTrue(ReadyCatalog.validPhoto("colmado/leche-rica-entera-1-l.webp"))
        assertTrue(ReadyCatalog.validPhoto("ferreteria/martillo_16oz.jpg"))
        for (bad in listOf("../colmado.csv", "colmado/../../x.webp", "colmado/x.svg", "/etc/x.png", "colmado/sub/x.webp", "Colmado/X.webp", "colmado/.x.webp", "x.webp"))
            assertFalse(ReadyCatalog.validPhoto(bad), bad)
        assertEquals("/v1/plantillas/fotos/colmado/leche.webp", ReadyCatalog.photoPath("colmado/leche.webp"))
        // La columna "foto" se lee del CSV, y una foto mala se reporta.
        val (t, problems) = ProductTemplates.parseCsv("colmado", "Colmado", "nombre,categoria,precio,foto\nLeche,Lácteos,110,colmado/leche.webp\nPan,Panadería,10,../pan.png\n")
        assertEquals("colmado/leche.webp", t.items[0].photo)
        assertEquals(1, problems.size, "$problems")
        assertTrue(problems.single().contains("la foto ../pan.png no es válida"))
        // El icono de cada categoría (cuando no hay foto).
        assertEquals("dairy", ReadyCatalog.iconKey("Lácteos y huevos"))
        assertEquals("phone", ReadyCatalog.iconKey("Pantallas iPhone"))
        assertEquals("bread", ReadyCatalog.iconKey("Panadería"))
        assertEquals("clothes", ReadyCatalog.iconKey("Pantalones y jeans"))
        assertEquals("liquor", ReadyCatalog.iconKey("Cervezas y licores"))
        assertEquals("tools", ReadyCatalog.iconKey("Cerrajería"))
        assertEquals("generic", ReadyCatalog.iconKey("Otras cosas"))
    }
}
