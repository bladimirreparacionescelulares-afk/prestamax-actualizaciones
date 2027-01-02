package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.AskPrice
import com.vitrinapos.data.DrugInfo
import com.vitrinapos.data.Op
import com.vitrinapos.data.WashPrices
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import com.vitrinapos.data.OnlineCatalog
import com.vitrinapos.data.OnlineCatalogConfig
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Catálogo en línea: el ajuste (se guarda y llega a los equipos como los demás), el enlace y qué productos salen. */
class CatalogoEnLineaCoreTest {
    @Test
    fun elAjusteSeGuardaYSeLee() {
        val c = OnlineCatalogConfig(on = true, prices = false, soldOut = false, hiddenCats = listOf(3, 3, 7), offers = false, whatsappPhone = " 849-409-8756 x",
            delivery = false, color = "morado", cover = "portada_1.jpg", hiddenAreas = listOf(2, 2), hiddenProducts = listOf(10, 11, 10), services = false)
        val back = OnlineCatalog.parse(OnlineCatalog.encode(c))
        assertTrue(back.on); assertFalse(back.prices); assertFalse(back.soldOut); assertFalse(back.offers); assertFalse(back.delivery); assertFalse(back.services)
        assertEquals(listOf(3L, 7L), back.hiddenCats)
        assertEquals(listOf(2L), back.hiddenAreas); assertEquals(listOf(10L, 11L), back.hiddenProducts)
        assertTrue(OnlineCatalog.parse("{\"on\":true}").services, "los servicios salen de fábrica")
        // Los escondidos tienen un tope (el ajuste viaja con la configuración del negocio).
        assertEquals(OnlineCatalog.MAX_HIDDEN, OnlineCatalog.clean(c.copy(hiddenProducts = (1L..9000L).toList())).hiddenProducts.size)
        assertEquals("849-409-8756", back.whatsappPhone)
        assertEquals("morado", back.color); assertEquals("portada_1.jpg", back.cover)
        // Lo que no se entiende queda como de fábrica (nunca rompe la configuración).
        assertEquals("verde", OnlineCatalog.parse(OnlineCatalog.encode(c.copy(color = "rosado", cover = "../x"))).color)
        assertEquals("", OnlineCatalog.parse(OnlineCatalog.encode(c.copy(cover = "../../clave"))).cover)
        assertFalse(OnlineCatalog.parse("{basura").on)
        assertFalse(OnlineCatalog.config(AppSettings()).on, "apagado de fábrica")
        // Viaja en la configuración del negocio (toMap / fromMap), como cualquier ajuste que se sincroniza.
        val s = AppSettings().copy(catalogConfig = OnlineCatalog.encode(c))
        assertEquals(s.catalogConfig, s.toMap()[OnlineCatalog.SETTING])
        assertTrue(OnlineCatalog.config(AppSettings.fromMap(s.toMap())).on)
        assertFalse(OnlineCatalog.SETTING in AppSettings.LOCAL_KEYS, "es del negocio: se sincroniza con la nube y los demás equipos")
    }

    @Test
    fun enlaceWhatsappEImpuesto() {
        assertEquals("https://api.facturaprord.online/c/bladitech", OnlineCatalog.link("https://api.facturaprord.online/reservas", "bladitech"))
        assertEquals("https://reservas.vitrinapos.com/c/bladitech", OnlineCatalog.link("https://reservas.vitrinapos.com/", "bladitech"))
        assertEquals("", OnlineCatalog.link("", "bladitech")); assertEquals("", OnlineCatalog.link("https://x.com", ""))
        val s = AppSettings().copy(phone = "809-555-0100", whatsappCountry = "1")
        assertEquals("18095550100", OnlineCatalog.whatsapp(OnlineCatalogConfig(), s))
        assertEquals("18494098756", OnlineCatalog.whatsapp(OnlineCatalogConfig(whatsappPhone = "849-409-8756"), s))
        assertNull(OnlineCatalog.whatsapp(OnlineCatalogConfig(), AppSettings().copy(phone = "")))
        assertEquals("Precios en RD$ con ITBIS incluido", OnlineCatalog.taxNote(AppSettings().copy(currencySymbol = "RD$", taxRate = 18.0, pricesIncludeTax = true)))
        assertEquals("Precios en RD$ más ITBIS", OnlineCatalog.taxNote(AppSettings().copy(currencySymbol = "RD$", taxRate = 18.0, pricesIncludeTax = false)))
        assertEquals("Precios en RD$", OnlineCatalog.taxNote(AppSettings().copy(currencySymbol = "RD$", taxRate = 0.0)))
        assertEquals("audifonos bluetooth", OnlineCatalog.norm("Audífonos BLUETOOTH "))
    }

    @Test
    fun queProductosSalen() = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("catalogo-core").toFile()))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.id == admin }
        val fundas = r.saveCategory(null, "Fundas", 0xFF0E7C6B)
        fun p(n: String, price: Long, stock: Double, cat: Long? = null) = ProductDraft(null, n, "", cat, null, price / 2, price, stock, 0.0, "und", true, true, null, "")
        fun get(id: Long) = r.db.productQueries.selectById(id).executeAsOne()
        val cel = get(r.saveProduct(p("Galaxy A15", 990_000, 3.0).copy(serialized = true)))
        val funda = get(r.saveProduct(p("Funda A15", 40_000, 5.0, fundas)))
        val agotado = get(r.saveProduct(p("Reloj S8", 230_000, 0.0)))
        val servicio = get(r.saveProduct(p("Cambio de pantalla", 250_000, 0.0).copy(isService = true, trackStock = false)))
        val consultar = get(r.saveProduct(p("Equipo mojado", 100, 0.0).copy(isService = true, trackStock = false, askPrice = AskPrice(true))))
        val lavado = get(r.saveProduct(p("Lavado completo", 50_000, 0.0).copy(isService = true, trackStock = false,
            washPrices = WashPrices(mapOf("CARRO" to 50_000, "YIPETA" to 70_000, "MOTO" to 0)))))
        val paquete = get(r.saveProduct(p("10 masajes", 900_000, 0.0).copy(sessions = 10)))
        val receta = get(r.saveProduct(p("Amoxicilina 500 mg", 25_000, 9.0).copy(drug = DrugInfo(rx = true))))
        val c = OnlineCatalogConfig(on = true)
        assertTrue(OnlineCatalog.shown(cel, c), "los celulares con IMEI sí salen")
        assertTrue(OnlineCatalog.shown(funda, c))
        assertTrue(OnlineCatalog.shown(agotado, c), "agotado sale con la etiqueta")
        assertFalse(OnlineCatalog.shown(agotado, c.copy(soldOut = false)))
        assertFalse(OnlineCatalog.shown(servicio, c), "los servicios no van entre los productos")
        assertFalse(OnlineCatalog.shown(funda, c.copy(hiddenCats = listOf(fundas))), "categoría escondida")
        assertFalse(OnlineCatalog.shown(cel, c.copy(hiddenProducts = listOf(cel.id))), "escondido a mano")
        assertFalse(OnlineCatalog.shown(receta, c), "los de receta nunca")
        // Servicios: con su precio, "Desde" el más bajo (lavadero) o "Consultar"; nunca los paquetes de sesiones.
        assertTrue(OnlineCatalog.serviceShown(servicio, c) && OnlineCatalog.serviceShown(consultar, c) && OnlineCatalog.serviceShown(lavado, c))
        assertFalse(OnlineCatalog.serviceShown(paquete, c)); assertFalse(OnlineCatalog.serviceShown(cel, c))
        assertFalse(OnlineCatalog.serviceShown(servicio, c.copy(services = false)), "con Servicios apagado")
        assertFalse(OnlineCatalog.serviceShown(servicio, c.copy(hiddenProducts = listOf(servicio.id))))
        assertEquals(OnlineCatalog.SvcPrice.PRICE to 250_000L, OnlineCatalog.servicePrice(servicio))
        assertEquals(OnlineCatalog.SvcPrice.ASK, OnlineCatalog.servicePrice(consultar).first)
        assertEquals(OnlineCatalog.SvcPrice.FROM to 50_000L, OnlineCatalog.servicePrice(lavado))
        r.deleteProduct(cel.id)
        assertFalse(OnlineCatalog.shown(get(cel.id), c), "los inactivos no")
    }

    @Test
    fun areasDelNegocio() = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("catalogo-areas").toFile()))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first { it.id == admin }
        val colmado = r.applyLocal(Op.SaveArea(null, "Colmado", 0xFF0E7C6B, "")).jsonPrimitive.long
        val repuestos = r.applyLocal(Op.SaveArea(null, "Repuestos", 0xFF0E7C6B, "")).jsonPrimitive.long
        fun p(n: String, area: Long?) = ProductDraft(null, n, "", null, null, 100, 1_000, 5.0, 0.0, "und", true, true, null, "", areaId = area)
        fun get(id: Long) = r.db.productQueries.selectById(id).executeAsOne()
        val arroz = get(r.saveProduct(p("Arroz", colmado)))
        val bujia = get(r.saveProduct(p("Bujía", repuestos)))
        val suelto = get(r.saveProduct(p("Hielo", null)))
        val c = OnlineCatalogConfig(on = true, hiddenAreas = listOf(repuestos))
        // Con las áreas apagadas no cuentan; encendidas, "Repuestos" no sale y lo que no tiene área siempre sale.
        val off = AppSettings().copy(areasOn = false)
        assertTrue(OnlineCatalog.shown(bujia, c, OnlineCatalog.areaOf(bujia, emptyMap(), off)))
        val on = AppSettings().copy(areasOn = true)
        assertTrue(OnlineCatalog.shown(arroz, c, OnlineCatalog.areaOf(arroz, emptyMap(), on)))
        assertFalse(OnlineCatalog.shown(bujia, c, OnlineCatalog.areaOf(bujia, emptyMap(), on)), "área escondida")
        assertTrue(OnlineCatalog.shown(suelto, c, OnlineCatalog.areaOf(suelto, emptyMap(), on)), "sin área siempre sale")
        // El área de la categoría cuenta cuando el producto no tiene la suya.
        val conCat = suelto.copy(areaId = null, categoryId = 77)
        assertEquals(repuestos, OnlineCatalog.areaOf(conCat, mapOf(77L to repuestos), on))
        assertEquals("Colmado · Repuestos no sale", OnlineCatalog.areasText(listOf("Colmado" to true, "Repuestos" to false)))
        assertEquals("Colmado y Ferretería · Repuestos no sale", OnlineCatalog.areasText(listOf("Colmado" to true, "Ferretería" to true, "Repuestos" to false)))
    }

    @Test
    fun dibujitosYNuevos() {
        assertEquals("🔋", OnlineCatalog.icon("Batería A10", "Repuestos"))
        assertEquals("📱", OnlineCatalog.icon("Pantalla A12 original", "Repuestos"), "una pantalla de celular no es un pantalón")
        assertEquals("🛡️", OnlineCatalog.icon("Funda A12 transparente", "Fundas"))
        assertEquals("📱", OnlineCatalog.icon("Xiaomi Redmi 13C", "Celulares"), "por la categoría")
        assertEquals("🍚", OnlineCatalog.icon("Arroz Selecto 10 lb"))
        assertEquals("🛍️", OnlineCatalog.icon("Zzz", null))
        assertEquals("💧", OnlineCatalog.icon("Equipo mojado"))
        val now = 100L * 86_400_000L
        val old = now - 40L * 86_400_000L
        assertEquals(setOf(3L), OnlineCatalog.newIds(mapOf(1L to old, 2L to old, 3L to now - 86_400_000L), now))
        assertTrue(OnlineCatalog.newIds(mapOf(1L to now, 2L to now), now).isEmpty(), "un catálogo recién armado no es todo nuevo")
        assertTrue(OnlineCatalog.newIds(mapOf(1L to old, 2L to now, 3L to now), now).isEmpty(), "una importación de golpe no")
    }
}
