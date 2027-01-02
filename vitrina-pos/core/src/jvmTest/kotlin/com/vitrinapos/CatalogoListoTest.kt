package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ProductTemplate
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.TemplateItem
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Catálogo listo para tu negocio: qué listas le tocan a cada negocio, cómo se leen los CSV y cómo se juntan dos listas. */
class CatalogoListoTest {
    private fun fixture(name: String) = assertNotNull(javaClass.getResource("/plantillas-prueba/$name")).readText()

    private fun settings(type: BusinessType?) = type?.apply(AppSettings()) ?: AppSettings()

    @Test
    fun cadaTipoDeNegocioVeSoloSusListas() {
        fun ids(t: BusinessType?) = ProductTemplates.forSettings(settings(t)).map { it.id }
        assertEquals(listOf("colmado"), ids(BusinessType.COLMADO))
        assertEquals(listOf("supermercado"), ids(BusinessType.SUPER))
        assertEquals(listOf("ferreteria"), ids(BusinessType.HARDWARE))
        assertEquals(listOf("farmacia"), ids(BusinessType.PHARMACY))
        assertEquals(listOf("celulares", "taller"), ids(BusinessType.PHONES), "celulares trae el taller encendido: dos listas")
        assertEquals(listOf("taller"), ids(BusinessType.REPAIR))
        assertEquals(listOf("ropa"), ids(BusinessType.CLOTHES))
        assertEquals(listOf("belleza"), ids(BusinessType.SPA))
        assertEquals(listOf("lavadero"), ids(BusinessType.CARWASH))
        assertEquals(emptyList(), ids(BusinessType.OTHER), "Otro: se escoge a mano")
        assertEquals(emptyList(), ids(null), "sin tipo elegido: se escoge a mano")
        // Los módulos suman su lista: un colmado con el taller comprado como extra, una ferretería con farmacia, Otro con lavadero.
        // Encendido sin extra (quedó de otro tipo) no la suma: la regla única ve el tipo.
        val col = settings(BusinessType.COLMADO).copy(modTaller = true)
        assertEquals(listOf("colmado", "taller"), ProductTemplates.forSettings(col, com.vitrinapos.data.FeatureCtx(col, extras = listOf(com.vitrinapos.data.PlanModules.WORKSHOP))).map { it.id })
        assertEquals(listOf("colmado"), ProductTemplates.forSettings(col).map { it.id })
        val hw = settings(BusinessType.HARDWARE).copy(modPharma = true)
        assertEquals(listOf("ferreteria", "farmacia"), ProductTemplates.forSettings(hw, com.vitrinapos.data.FeatureCtx(hw, extras = listOf(com.vitrinapos.data.PlanModules.PHARMA))).map { it.id })
        assertEquals(listOf("lavadero"), ProductTemplates.forSettings(settings(BusinessType.OTHER).copy(modCarwash = true)).map { it.id })
        val spa = settings(BusinessType.COLMADO).copy(modSpa = true)
        assertEquals(listOf("colmado", "belleza"), ProductTemplates.forSettings(spa, com.vitrinapos.data.FeatureCtx(spa, extras = listOf(com.vitrinapos.data.PlanModules.SPA))).map { it.id })
        // Por qué sale cada una.
        assertEquals(listOf("Tu tipo de negocio", "Tienes el taller"), ProductTemplates.forSettings(settings(BusinessType.PHONES)).map { it.why })
        // Todas las listas del mapa existen en el registro, con título, figura y color; ninguna dice "ejemplo".
        for (id in ProductTemplates.byType.values) assertNotNull(ProductTemplates.kind(id), id)
        val ids = ProductTemplates.kinds.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(listOf("colmado", "ferreteria", "farmacia", "celulares", "supermercado", "licoreria", "repuestos", "belleza", "agropecuaria", "libreria",
            "ropa", "panaderia", "electrodomesticos", "bazar", "taller", "lavadero").all { it in ids })
        assertTrue(ProductTemplates.kinds.all { it.title.isNotBlank() && it.icon.isNotBlank() && it.emoji.isNotBlank() && (it.color ushr 24) == 0xFFL && !it.title.contains("ejemplo", true) })
        assertEquals("Supermercado", ProductTemplates.forBusiness(BusinessType.SUPER.name)?.title)
        assertNull(ProductTemplates.forBusiness(BusinessType.OTHER.name))
        assertEquals("en una ferretería", ProductTemplates.wherePhrase("HARDWARE"))
    }

    @Test
    fun unaListaSinArchivoNoSale() {
        val picks = ProductTemplates.forSettings(settings(BusinessType.PHONES)).map { it.id }
        // El servidor solo tiene celulares (todavía no hay lista del taller): solo sale celulares.
        assertEquals(listOf("celulares"), ProductTemplates.onlyAvailable(picks, setOf("colmado", "celulares")) { it })
        // Sin saber todavía qué hay (sin respuesta del servidor), se muestran las que le tocan.
        assertEquals(picks, ProductTemplates.onlyAvailable(picks, null) { it })
        // "¿Vendes algo más?": las demás que existen, sin las que ya están, y con buscador (sin tildes ni mayúsculas).
        val available = setOf("colmado", "celulares", "taller", "licoreria", "ferreteria")
        assertEquals(listOf("colmado", "ferreteria", "licoreria"), ProductTemplates.others(picks, available).map { it.id })
        assertEquals(listOf("licoreria"), ProductTemplates.others(picks, available, "LICORERIA").map { it.id })
        assertEquals(listOf("ferreteria"), ProductTemplates.others(picks, available, "plomería").map { it.id })
        assertEquals(emptyList(), ProductTemplates.others(picks, available, "joyería"))
    }

    @Test
    fun leeLasColumnasPorSuTitulo() {
        // Con "marca" y en otro orden.
        val (t, problems) = ProductTemplates.parseCsv("taller", "Repuestos de taller", fixture("taller.csv"))
        assertEquals(emptyList(), problems)
        assertEquals(30, t.items.size)
        val p = t.items.first()
        assertEquals(TemplateItem("Pantalla iPhone 11", "Repuestos", "und", "18", 280_000, "", "Genérica"), p)
        assertEquals("UNI-T", t.items.first { it.name == "Multímetro digital" }.brand)
        // Sin "marca" (los archivos de antes) se leen igual, con la marca vacía.
        val old = "nombre,categoria,unidad,itbis,precio,codigo\nArroz,Víveres,libra,exento,40,\nCloro,Limpieza,galón,18,,\n"
        val (o, op) = ProductTemplates.parseCsv("x", "Prueba", old)
        assertEquals(emptyList(), op)
        assertEquals(listOf("", ""), o.items.map { it.brand })
        assertEquals(4_000L, o.items[0].price); assertEquals("libra", o.items[0].unit); assertNull(o.items[1].price)
        // Títulos con tildes y mayúsculas; las columnas que faltan toman su valor de siempre.
        val (m, mp) = ProductTemplates.parseCsv("x", "Prueba", "Categoría,Nombre,Marca\nBebidas,Malta Morena,Cervecería\n")
        assertEquals(emptyList(), mp)
        assertEquals(TemplateItem("Malta Morena", "Bebidas", "und", "18", null, "", "Cervecería"), m.items.single())
        // Falta el nombre, o una columna que no se entiende: se avisa.
        assertTrue(ProductTemplates.parseCsv("x", "P", "categoria,precio\nA,1\n").second.any { it.contains("faltan las columnas nombre") })
        assertTrue(ProductTemplates.parseCsv("x", "P", "nombre,categoria,precios\nA,B,1\n").second.any { it.contains("no se entienden: precios") })
        // Las listas de verdad (las de antes, sin marca) siguen sin problemas.
        val real = File("../server/src/main/resources/plantillas/colmado.csv")
        if (real.exists()) assertEquals(emptyList(), ProductTemplates.parseCsv("colmado", "Colmado y minimarket", real.readText()).second)
    }

    @Test
    fun dosListasJuntasSinRepetir() {
        val cel = ProductTemplate("celulares", "Celulares y accesorios", listOf(
            TemplateItem("Pantalla iPhone 11", "Repuestos"), TemplateItem("Mica de vidrio iPhone 11", "Micas"),
            TemplateItem("Cable USB a USB-C 1 m", "Cables y adaptadores"),
        ))
        val taller = ProductTemplates.parseCsv("taller", "Repuestos de taller", fixture("taller.csv")).first
        val lines = ProductTemplates.merge(listOf(cel, taller))
        // Los que están en las dos listas salen una sola vez (con la categoría de la primera).
        assertEquals(cel.items.size + taller.items.size - 2, lines.size)
        assertEquals(lines.size, lines.map { it.item.name.lowercase() }.toSet().size)
        assertEquals("celulares", lines.first { it.item.name == "Pantalla iPhone 11" }.kindId)
        // Las categorías que se llaman igual en las dos llevan el nombre de la lista; las demás, no.
        val sections = ProductTemplates.sections(lines).map { it.first }
        assertTrue("Repuestos · Celulares y accesorios" in sections && "Repuestos · Repuestos de taller" in sections, "$sections")
        assertTrue("Herramientas" in sections && "Micas" in sections)
        // Al agregar, cada producto conserva su categoría de verdad (sin el nombre de la lista).
        assertEquals("Repuestos", lines.first { it.item.name == "Pantalla Samsung A15" }.item.category)
        assertEquals(10, ProductTemplates.sections(lines).first { it.first == "Herramientas" }.second)
        // Una sola lista: igual que antes.
        assertEquals(taller.items.map { it.category }, ProductTemplates.merge(listOf(taller)).map { it.section })
        // Buscar en la lista: por nombre, marca o categoría, sin tildes.
        assertEquals(listOf("Multímetro digital"), ProductTemplates.search(lines, "multimetro").map { it.item.name })
        assertEquals(3, ProductTemplates.search(lines, "samsung").size)
        assertEquals(lines, ProductTemplates.search(lines, "  "))
        // Así queda anotada la importación de dos listas, y Poner precios las reconoce.
        val ks = listOf(ProductTemplates.kind("celulares")!!, ProductTemplates.kind("taller")!!)
        val file = ProductTemplates.fileName(ks)
        assertEquals("Plantilla: Celulares y accesorios + Repuestos de taller", file)
        assertEquals(ks, ProductTemplates.kindsOfFile(file))
        assertEquals(listOf(ProductTemplates.kind("colmado")), ProductTemplates.kindsOfFile("Plantilla: Colmado y minimarket"))
        assertEquals(emptyList(), ProductTemplates.kindsOfFile("productos.xlsx"))
    }

    @Test
    fun tresMilProductosRapido() {
        val big = ProductTemplate("supermercado", "Supermercado", (1..3_500).map { TemplateItem("Producto $it", "Categoría ${it % 40}", price = 1_000L + it, brand = "Marca ${it % 90}") })
        val t0 = System.nanoTime()
        val lines = ProductTemplates.merge(listOf(big, ProductTemplate("colmado", "Colmado", big.items.take(500))))
        val found = ProductTemplates.search(lines, "marca 7")
        val (toLoad, existing) = ProductTemplates.planLines(lines, emptyList())
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(3_500, lines.size)
        assertEquals(40, ProductTemplates.sections(lines).size)
        assertTrue(found.isNotEmpty())
        assertEquals(3_500 to 0, toLoad.size to existing.size)
        assertTrue(ms < 3_000, "tardó $ms ms")
    }
}
