package com.vitrinapos

import com.vitrinapos.data.AppSettings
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
            delivery = false, color = "morado", cover = "portada_1.jpg")
        val back = OnlineCatalog.parse(OnlineCatalog.encode(c))
        assertTrue(back.on); assertFalse(back.prices); assertFalse(back.soldOut); assertFalse(back.offers); assertFalse(back.delivery)
        assertEquals(listOf(3L, 7L), back.hiddenCats)
        assertEquals("849-409-8756", back.whatsappPhone)
        assertEquals("morado", back.color); assertEquals("portada_1.jpg", back.cover)
        // Lo que no se entiende queda como de fábrica (nunca rompe la configuración).
        assertEquals("verde", OnlineCatalog.parse(OnlineCatalog.encode(c.copy(color = "rosado", cover = "../x"))).color)
        assertEquals("", OnlineCatalog.parse(OnlineCatalog.encode(c.copy(cover = "../../clave"))).cover)
        assertFalse(OnlineCatalog.parse("{basura").on)
        assertFalse(OnlineCatalog.config(AppSettings()).on, "apagado de fábrica")
        // Viaja en la configuración del negocio (toMap / fromMap), como cualquier ajuste que se sincroniza.
        val s = AppSettings(catalogConfig = OnlineCatalog.encode(c))
        assertEquals(s.catalogConfig, s.toMap()[OnlineCatalog.SETTING])
        assertTrue(OnlineCatalog.config(AppSettings.fromMap(s.toMap())).on)
        assertFalse(OnlineCatalog.SETTING in AppSettings.LOCAL_KEYS, "es del negocio: se sincroniza con la nube y los demás equipos")
    }

    @Test
    fun enlaceWhatsappEImpuesto() {
        assertEquals("https://api.facturaprord.online/c/bladitech", OnlineCatalog.link("https://api.facturaprord.online/reservas", "bladitech"))
        assertEquals("https://reservas.vitrinapos.com/c/bladitech", OnlineCatalog.link("https://reservas.vitrinapos.com/", "bladitech"))
        assertEquals("", OnlineCatalog.link("", "bladitech")); assertEquals("", OnlineCatalog.link("https://x.com", ""))
        val s = AppSettings(phone = "809-555-0100", whatsappCountry = "1")
        assertEquals("18095550100", OnlineCatalog.whatsapp(OnlineCatalogConfig(), s))
        assertEquals("18494098756", OnlineCatalog.whatsapp(OnlineCatalogConfig(whatsappPhone = "849-409-8756"), s))
        assertNull(OnlineCatalog.whatsapp(OnlineCatalogConfig(), AppSettings(phone = "")))
        assertEquals("Precios en RD$ con ITBIS incluido", OnlineCatalog.taxNote(AppSettings(currencySymbol = "RD$", taxRate = 18.0, pricesIncludeTax = true)))
        assertEquals("Precios en RD$ más ITBIS", OnlineCatalog.taxNote(AppSettings(currencySymbol = "RD$", taxRate = 18.0, pricesIncludeTax = false)))
        assertEquals("Precios en RD$", OnlineCatalog.taxNote(AppSettings(currencySymbol = "RD$", taxRate = 0.0)))
        assertEquals("audifonos bluetooth", OnlineCatalog.norm("Audífonos BLUETOOTH "))
    }

    @Test
    fun queProductosSalen() = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("catalogo-core").toFile()))
        val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        val fundas = r.saveCategory(null, "Fundas", 0xFF0E7C6B)
        fun p(n: String, price: Long, stock: Double, cat: Long? = null) = ProductDraft(null, n, "", cat, null, price / 2, price, stock, 0.0, "und", true, true, null, "")
        fun get(id: Long) = r.db.productQueries.selectById(id).executeAsOne()
        val cel = get(r.saveProduct(p("Galaxy A15", 990_000, 3.0).copy(serialized = true)))
        val funda = get(r.saveProduct(p("Funda A15", 40_000, 5.0, fundas)))
        val agotado = get(r.saveProduct(p("Reloj S8", 230_000, 0.0)))
        val servicio = get(r.saveProduct(p("Cambio de pantalla", 250_000, 0.0).copy(isService = true, trackStock = false)))
        val c = OnlineCatalogConfig(on = true)
        assertTrue(OnlineCatalog.shown(cel, c, null), "los celulares con IMEI sí salen")
        assertTrue(OnlineCatalog.shown(funda, c, null))
        assertTrue(OnlineCatalog.shown(agotado, c, null), "agotado sale con la etiqueta")
        assertFalse(OnlineCatalog.shown(agotado, c.copy(soldOut = false), null))
        assertFalse(OnlineCatalog.shown(servicio, c, null), "los servicios no")
        assertFalse(OnlineCatalog.shown(funda, c.copy(hiddenCats = listOf(fundas)), null), "categoría escondida")
        assertFalse(OnlineCatalog.shown(cel, c, false), "escondido a mano")
        r.deleteProduct(cel.id)
        assertFalse(OnlineCatalog.shown(get(cel.id), c, null), "los inactivos no")
    }
}
