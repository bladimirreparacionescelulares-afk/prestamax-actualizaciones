package com.vitrinapos

import com.vitrinapos.data.PickSearch
import com.vitrinapos.data.ProductTemplates
import com.vitrinapos.data.Scale
import com.vitrinapos.data.SellTimes
import com.vitrinapos.data.SheetEdit
import com.vitrinapos.data.Units
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "¿Cómo lo vendes?" (las unidades agrupadas), el buscador de categorías y el "20*" de Vender. */
class UnidadesYMultiplicadorTest {
    @Test
    fun gruposYNombres() {
        assertEquals(listOf("Por unidad", "Por peso (báscula)", "Por medida", "Otros"), Units.groups.map { it.title })
        assertEquals(listOf("und", "funda", "paquete", "caja", "docena", "sobre", "cajetilla", "botella", "lata", "rollo", "saco", "par"), Units.groups[0].options.map { it.code })
        assertEquals(listOf("lb", "oz", "kg"), Units.groups[1].options.map { it.code })
        assertEquals(listOf("galón", "litro", "m", "pie", "yarda"), Units.groups[2].options.map { it.code })
        // Los pesos del selector son los de la báscula.
        assertEquals(Scale.weightUnits.toSet(), Units.groups[1].options.map { it.code }.toSet())
        // Los códigos que ya se guardaban siguen igual.
        listOf("und", "kg", "lb", "m", "caja", "par", "paquete", "servicio").forEach { assertTrue(Units.known(it), it) }
        assertEquals("Unidad", Units.label("und")); assertEquals("Libra", Units.label("lb")); assertEquals("Kilo", Units.label("kg"))
        assertEquals("Onza", Units.label("oz")); assertEquals("Metro", Units.label("m")); assertEquals("Funda", Units.label("funda"))
        assertEquals("Galón", Units.label("galón")); assertEquals("Servicio", Units.label("servicio"))
        // Otras formas de escribirla.
        assertEquals("lb", Units.code("Libras")); assertEquals("galón", Units.code("galon")); assertEquals("und", Units.code("Unidad"))
        assertEquals("m", Units.code("metros")); assertEquals("litro", Units.code("lt")); assertEquals("Libra", Units.label("libra"))
        // Una unidad propia se queda y se ve.
        assertFalse(Units.known("bulto")); assertEquals("bulto", Units.code("bulto")); assertEquals("Bulto", Units.label("bulto"))
        assertNull(Units.groupOf("bulto")); assertEquals("Por peso (báscula)", Units.groupOf("lb")?.title)
        // "Por medida" en la ficha: galón, litro, metro, pie y yarda (escritos de cualquier forma); lo demás no.
        listOf("galón", "galon", "Litros", "metros", "m", "pie", "yarda").forEach { assertTrue(Units.isMeasure(it), it) }
        listOf("und", "funda", "lb", "kg", "servicio", "bulto").forEach { assertFalse(Units.isMeasure(it), it) }
    }

    @Test
    fun enterasYConDecimales() {
        listOf("und", "funda", "docena", "sobre", "cajetilla", "botella", "lata", "rollo", "saco", "caja", "par", "paquete").forEach {
            assertTrue(Units.isCount(it), it)
            assertFalse(SheetEdit.decimalUnit(it), "$it se cuenta entera en la hoja")
        }
        listOf("lb", "kg", "oz", "galón", "litro", "m", "pie", "yarda").forEach {
            assertFalse(Units.isCount(it), it)
            assertTrue(SheetEdit.decimalUnit(it), "$it lleva decimales")
        }
        assertEquals("20 unidades", Units.count(20.0, "und")); assertEquals("1 libra", Units.count(1.0, "lb"))
        assertEquals("3 fundas", Units.count(3.0, "funda")); assertEquals("2 galones", Units.count(2.0, "galón"))
        assertEquals("4 pares", Units.count(4.0, "par")); assertEquals("1.5 libras", Units.count(1.5, "lb"))
    }

    @Test
    fun lasUnidadesDeLasPlantillasEstanEnElSelector() {
        ProductTemplates.UNITS.forEach { u -> assertTrue(Units.known(ProductTemplates.appUnit(u)), "$u → ${ProductTemplates.appUnit(u)}") }
        assertEquals("lb", ProductTemplates.appUnit("libra")); assertEquals("m", ProductTemplates.appUnit("metro"))
        assertEquals("Yarda", Units.label(ProductTemplates.appUnit("yarda")))
    }

    @Test
    fun buscarCategorias() {
        val cats = listOf("Galletas, dulces y picaderas", "galletas", "Embutidos (por libra)", "Bebés", "Lácteos y huevos")
        assertEquals(cats, PickSearch.filter(cats, "") { it })
        // Sin tildes ni mayúsculas; primero las que empiezan así.
        assertEquals(listOf("Galletas, dulces y picaderas", "galletas"), PickSearch.filter(cats, "GAL") { it })
        assertEquals(listOf("Bebés"), PickSearch.filter(cats, "bebes") { it })
        assertEquals(listOf("Lácteos y huevos"), PickSearch.filter(cats, "huev") { it })
        assertTrue(PickSearch.canCreate(cats, "gal"))
        assertFalse(PickSearch.canCreate(cats, "  GALLETAS "), "ya existe (sin contar mayúsculas)")
        assertFalse(PickSearch.canCreate(cats, "lacteos y  huevos"), "ya existe (sin contar tildes ni espacios)")
        assertFalse(PickSearch.canCreate(cats, "  "))
    }

    @Test
    fun multiplicador() {
        fun q(t: String) = SellTimes.parse(t)
        assertEquals(20, q("20*")?.qty); assertEquals("", q("20*")?.rest)
        assertEquals(20, q("20 *")?.qty); assertEquals(20, q("20x")?.qty); assertEquals(20, q("20 X menta")?.qty)
        assertEquals("menta", q("20* menta")?.rest); assertEquals("menta", q("20*menta")?.rest)
        assertEquals(20, q("20× menta")?.qty)
        // El lector escribe la cantidad pegada al código.
        q("20*7622210100658")!!.let { assertEquals(20, it.qty); assertEquals("7622210100658", it.rest) }
        q("20x7622210100658")!!.let { assertEquals(20, it.qty); assertEquals("7622210100658", it.rest) }
        // El prefijo, para ponerlo en negrita.
        assertEquals("20* ", q("20* menta")?.prefix)
        // No es cantidad: nombres y códigos.
        assertNull(q("menta")); assertNull(q("7622210100658")); assertNull(q("2x1")); assertNull(q("3x4 foto")); assertNull(q("Halls 20*"))
        // 0 y más de 9999 no valen.
        q("0*")!!.let { assertNull(it.qty); assertEquals(SellTimes.RANGE_ERROR, it.error) }
        q("10000* menta")!!.let { assertNull(it.qty); assertNotNull(it.error); assertEquals("menta", it.rest) }
        assertEquals(9999, q("9999*")?.qty); assertEquals(1, q("1*")?.qty)
    }
}
