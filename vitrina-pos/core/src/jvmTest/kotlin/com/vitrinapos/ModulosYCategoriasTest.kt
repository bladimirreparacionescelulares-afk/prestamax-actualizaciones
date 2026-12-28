package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Categories
import com.vitrinapos.data.ImportItem
import com.vitrinapos.data.ImportPolicy
import com.vitrinapos.data.ModuleRow
import com.vitrinapos.data.ModuleVisibility
import com.vitrinapos.data.Op
import com.vitrinapos.data.PlanModules
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 1.90 · lo que vio el dueño de un colmado: en Configuración → Módulos salían el taller, el lavadero, la farmacia y el IMEI;
 * y quedaban dos categorías "20" vacías (en Vender salían "20" "20" después de "Todos").
 */
class ModulosYCategoriasTest {
    private fun settings(t: BusinessType?) = t?.apply(AppSettings()) ?: AppSettings().copy(businessType = "")
    private fun shown(s: AppSettings, extras: List<String>? = null) = ModuleRow.entries.filter { ModuleVisibility.shown(s, it, extras) }.toSet()

    @Test
    fun unColmadoVeSoloLoSuyo() {
        val colmado = settings(BusinessType.COLMADO)
        assertEquals(setOf(ModuleRow.LABELS), shown(colmado), "un colmado no ve taller, lavadero, masajes, farmacia, seguros, IMEI, variantes ni cotizaciones")
        // Con la nube: los módulos del plan general no cuentan (Negocio trae cotizaciones y variantes para cualquier negocio)...
        assertEquals(setOf(ModuleRow.LABELS), shown(colmado, emptyList()))
        // ...pero lo que el panel activó como extra sí sale, aunque no sea de su tipo.
        assertEquals(setOf(ModuleRow.LABELS, ModuleRow.TALLER, ModuleRow.PHARMA), shown(colmado, listOf(PlanModules.WORKSHOP, PlanModules.PHARMA)))
        // Lo que tiene datos nunca se esconde (un colmado que ya tiene cotizaciones las sigue viendo para apagarlas); encendido
        // sin datos (lo dejó otro tipo) ya no sale: la regla única ve el tipo, no el interruptor.
        assertEquals(setOf(ModuleRow.LABELS, ModuleRow.QUOTES), ModuleRow.entries.filter { ModuleVisibility.shown(colmado.copy(modQuotes = true), it, null, setOf(com.vitrinapos.data.Feature.QUOTES)) }.toSet())
        assertEquals(setOf(ModuleRow.LABELS), shown(colmado.copy(modQuotes = true)))
    }

    @Test
    fun cadaTipoConLoSuyoYOtroConTodo() {
        assertEquals(setOf(ModuleRow.TALLER, ModuleRow.IMEI, ModuleRow.VARIANTS, ModuleRow.QUOTES, ModuleRow.LABELS), shown(settings(BusinessType.PHONES)))
        assertEquals(setOf(ModuleRow.VARIANTS, ModuleRow.QUOTES, ModuleRow.LABELS), shown(settings(BusinessType.HARDWARE)))
        // La farmacia puede encender las cotizaciones (la tabla aprobada: "◯").
        assertEquals(setOf(ModuleRow.PHARMA, ModuleRow.INSURANCE, ModuleRow.LABELS, ModuleRow.QUOTES), shown(settings(BusinessType.PHARMACY)))
        assertEquals(setOf(ModuleRow.CARWASH), shown(settings(BusinessType.CARWASH)))
        // Otro o sin elegir: el dueño escoge, salen todos (aunque estén apagados).
        assertEquals(ModuleRow.entries.toSet(), shown(settings(BusinessType.OTHER).copy(modQuotes = false, modLabels = false)))
        assertEquals(ModuleRow.entries.toSet(), shown(settings(null)))
        assertEquals(ModuleRow.entries.toSet(), shown(AppSettings().copy(businessType = "ALGO_VIEJO")))
    }

    @Test
    fun laBasculaSaleSiElPanelLaActiva() {
        val phones = settings(BusinessType.PHONES)
        assertFalse(ModuleVisibility.scaleShown(phones, weighedProducts = false))
        assertFalse(ModuleVisibility.scaleShown(phones, false, emptyList()))
        assertTrue(ModuleVisibility.scaleShown(phones, false, listOf(PlanModules.SCALE)), "el panel la activó: sale aunque el negocio no pese")
        assertTrue(ModuleVisibility.scaleShown(settings(BusinessType.COLMADO), false, emptyList()), "un colmado pesa: sale sin extra")
        assertTrue(ModuleVisibility.scaleShown(phones, weighedProducts = true))
    }

    private fun repo() = Repository(ServerLikePlatform(Files.createTempDirectory("modulos-categorias").toFile()))

    @Test
    fun crearUnaCategoriaQueYaExisteUsaLaQueHay(): Unit = runBlocking {
        val r = repo()
        val viveres = r.saveCategory(null, "Víveres", 0xFF2E7D32)
        assertEquals(viveres, r.saveCategory(null, "viveres", 0xFF000000), "sin tildes ni mayúsculas es la misma")
        assertEquals(viveres, r.saveCategory(null, "  VÍVERES  ", 0xFF000000))
        // Tocar Guardar dos veces (o crearla otra vez desde un producto que no se guardó) no deja dos "20".
        val veinte = r.saveCategory(null, "20", 0xFF607D8B)
        assertEquals(veinte, r.saveCategory(null, "20", 0xFF607D8B))
        assertEquals(listOf("20", "Víveres"), r.db.categoryQueries.selectAll().executeAsList().map { it.name })
        // Cambiarle el nombre a uno que ya tiene otra no se permite; a sí misma (con otra mayúscula), sí.
        val e = assertFailsWith<RuleException> { r.saveCategory(veinte, "VIVERES", 0xFF607D8B) }
        assertEquals("Ya hay una categoría que se llama Víveres", e.message)
        assertEquals(viveres, r.saveCategory(viveres, "víveres", 0xFF2E7D32))
        assertEquals("víveres", r.db.categoryQueries.selectAll().executeAsList().first { it.id == viveres }.name)
        // Importar con "Viveres" (sin tilde) usa la categoría que hay.
        r.importProducts("lista.xlsx", ImportPolicy.ADD_STOCK, listOf(ImportItem(row = 2, name = "Arroz Selecto 5 lb", price = 32_500, category = "Viveres")))
        assertEquals(2, r.db.categoryQueries.selectAll().executeAsList().size)
        assertEquals(viveres, r.db.productQueries.selectActive().executeAsList().single { it.name == "Arroz Selecto 5 lb" }.categoryId)
    }

    @Test
    fun lasRepetidasVaciasSeQuitan(): Unit = runBlocking {
        val r = repo()
        // Como quedaron en el colmado (de antes de la 1.90): dos "20" vacías, y dos "Bebidas" (una con productos).
        r.db.categoryQueries.insert("20", 0); r.db.categoryQueries.insert("20", 0)
        r.db.categoryQueries.insert("Bebidas", 0); r.db.categoryQueries.insert("bebidas ", 0)
        r.db.categoryQueries.insert("Limpieza", 0)
        val cats = r.db.categoryQueries.selectAll().executeAsList()
        val (b1, b2) = cats.filter { Categories.key(it.name) == "bebidas" }.sortedBy { it.id }
        val limpieza = cats.single { it.name == "Limpieza" }.id
        r.saveProduct(ProductDraft(null, "Malta Morena", "", b2.id, null, 3_000, 5_000, 24.0, 0.0, "und", true, true, null, ""))
        r.saveProduct(ProductDraft(null, "Cloro", "", limpieza, null, 3_000, 6_000, 10.0, 0.0, "und", true, true, null, ""))
        waitProducts(r, 2)

        // Vender: solo las que tienen productos.
        assertEquals(listOf("bebidas ", "Limpieza"), Categories.withProducts(r.categories.value, r.products.value).map { it.name })
        // Se quita la "20" más nueva y la "Bebidas" vacía (queda la que tiene productos, aunque sea la más nueva).
        val veintes = cats.filter { it.name == "20" }.map { it.id }.sorted()
        assertEquals(listOf(veintes[1], b1.id).sorted(), Categories.emptyDuplicates(r.categories.value, r.products.value))
        assertEquals(2, r.removeEmptyDuplicateCategories())
        val left = r.db.categoryQueries.selectAll().executeAsList()
        assertEquals(listOf("20", "bebidas ", "Limpieza"), left.map { it.name })
        assertEquals(veintes[0], left.first().id)
        assertEquals(b2.id, r.db.productQueries.selectActive().executeAsList().single { it.name == "Malta Morena" }.categoryId, "la Malta sigue en su categoría")
        assertEquals(0, r.removeEmptyDuplicateCategories(), "ya no hay repetidas")

        // La operación revisa otra vez al aplicarse: la única de un nombre, o una con productos, no se borra.
        r.applyLocal(Op.DeleteCategory(veintes[0], onlyIfEmpty = true))
        r.applyLocal(Op.DeleteCategory(limpieza, onlyIfEmpty = true))
        assertEquals(3, r.db.categoryQueries.selectAll().executeAsList().size)
        r.db.categoryQueries.insert("Limpieza", 0)
        r.applyLocal(Op.DeleteCategory(limpieza, onlyIfEmpty = true))
        assertTrue(r.db.categoryQueries.selectAll().executeAsList().any { it.id == limpieza }, "tiene el cloro: no se borra aunque haya otra Limpieza")
        // Borrar a mano (sin onlyIfEmpty) sigue como siempre.
        r.applyLocal(Op.DeleteCategory(veintes[0]))
        assertFalse(r.db.categoryQueries.selectAll().executeAsList().any { it.id == veintes[0] })
        assertNotEquals(0, r.db.categoryQueries.selectAll().executeAsList().size)
    }

    private suspend fun waitProducts(r: Repository, n: Int) {
        repeat(100) { if (r.products.value.size >= n && r.categories.value.size >= 5) return; kotlinx.coroutines.delay(30) }
    }
}
