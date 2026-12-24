package com.vitrinapos

import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleKeyboard
import com.vitrinapos.data.ScaleKeyboard.Paper
import com.vitrinapos.data.ScaleSend
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * La hoja del teclado de la báscula (Merkato MK-LPS1 / Rongta RLS1000): las teclas, las medidas de la hoja original,
 * dónde va en el papel, la línea de corte con la orejita y el nombre que nunca se sale de su tecla.
 */
class HojaTecladoTest {
    /** Letra de mentira: cada letra mide 0.6 del tamaño en negrita y 0.55 en normal. */
    private val m = ScaleKeyboard.Measure { t, s, b -> t.length * s * if (b) 0.6f else 0.55f }

    @Test
    fun lasTeclasVanDeIzquierdaADerechaYDeArribaAAbajo() {
        assertEquals(112, ScaleKeyboard.KEYS)
        assertEquals(0 to 0, ScaleKeyboard.rowOf(1) to ScaleKeyboard.colOf(1))
        assertEquals(0 to 13, ScaleKeyboard.rowOf(14) to ScaleKeyboard.colOf(14))
        assertEquals(1 to 0, ScaleKeyboard.rowOf(15) to ScaleKeyboard.colOf(15), "el 15 empieza la fila 2")
        assertEquals(7 to 13, ScaleKeyboard.rowOf(112) to ScaleKeyboard.colOf(112))
        val c15 = ScaleKeyboard.cell(15)
        assertEquals(0.0, c15.x)
        assertEquals(ScaleKeyboard.FIRST_ROW_MM, c15.y, 1e-9)
        assertEquals(7, ScaleKeyboard.keyOf(7))
        assertEquals(112, ScaleKeyboard.keyOf(112))
        assertNull(ScaleKeyboard.keyOf(113), "del 113 en adelante no hay tecla")
        assertNull(ScaleKeyboard.keyOf(0))
        assertNull(ScaleKeyboard.keyOf(null))
        assertEquals(112, ScaleKeyboard.cells.map { it.key }.distinct().size)
    }

    @Test
    fun lasLetrasSonLasDeLaHojaOriginal() {
        assertEquals("Esc", ScaleKeyboard.keyChar(1))
        assertEquals("+", ScaleKeyboard.keyChar(14))
        assertEquals("Q", ScaleKeyboard.keyChar(15))
        assertEquals("}", ScaleKeyboard.keyChar(28))
        assertEquals("Enter", ScaleKeyboard.keyChar(40))
        assertEquals("Shift", ScaleKeyboard.keyChar(43))
        assertEquals("?", ScaleKeyboard.keyChar(56))
        assertEquals("Espacio", ScaleKeyboard.keyChar(59))
        assertEquals(ScaleKeyboard.ARROW_RIGHT, ScaleKeyboard.keyChar(61))
        assertEquals(ScaleKeyboard.ARROW_LEFT, ScaleKeyboard.keyChar(62))
        assertNull(ScaleKeyboard.keyChar(63), "el resto de la fila 5 va sin letra")
        assertTrue((71..112).all { ScaleKeyboard.keyChar(it) == null }, "las filas 6 a 8 solo llevan el número")
    }

    /** Las medidas sacadas de la hoja escaneada (300 ppp): las rayas caen a menos de 0.5 mm de las de la original. */
    @Test
    fun lasMedidasSonLasDeLaHojaOriginal() {
        assertEquals(204.06, ScaleKeyboard.gridW, 0.01)
        assertEquals(111.55, ScaleKeyboard.gridH, 0.01)
        // Las rayas de la hoja original, en mm desde la primera (medidas en el escaneo).
        val scanX = listOf(0.52, 14.27, 28.96, 43.70, 58.43, 73.10, 87.85, 102.55, 117.23, 131.99, 146.67, 161.41, 176.19, 190.86, 204.60).map { it - 0.52 }
        val scanY = listOf(0.54, 14.08, 28.08, 42.09, 56.07, 70.07, 84.11, 98.09, 112.10).map { it - 0.54 }
        scanX.forEachIndexed { i, v -> assertTrue(abs(ScaleKeyboard.colX(i) - v) <= 0.5, "raya vertical $i: ${ScaleKeyboard.colX(i)} contra $v") }
        scanY.forEachIndexed { i, v -> assertTrue(abs(ScaleKeyboard.rowY(i) - v) <= 0.5, "raya horizontal $i: ${ScaleKeyboard.rowY(i)} contra $v") }
    }

    @Test
    fun laHojaCabeEnCartaYEnA4Acostadas() {
        for (p in Paper.entries) {
            val l = ScaleKeyboard.Layout(p)
            assertTrue(p.wMm > p.hMm, "acostada")
            assertEquals(p.wMm - l.cutRight, l.cutLeft, 1e-9, "centrada a lo ancho")
            assertTrue(l.cutLeft >= 25 && l.titleY >= 15, "margen para la impresora (${p.label})")
            assertTrue(l.footerY <= p.hMm - 15, "el pie cabe (${p.label})")
            assertEquals(ScaleKeyboard.RULER_MM, l.rulerX2 - l.rulerX1, 1e-9)
            assertEquals(15, l.verticalLines().size)
            assertEquals(9, l.horizontalLines().size)
            assertEquals(ScaleKeyboard.gridW, l.verticalLines().last() - l.verticalLines().first(), 1e-9)
        }
        assertEquals(792f, Paper.CARTA.wPt, 0.01f)
        assertEquals(612f, Paper.CARTA.hPt, 0.01f)
        assertEquals(841.89f, Paper.A4.wPt, 0.01f)
        assertEquals(595.28f, Paper.A4.hPt, 0.01f)
    }

    @Test
    fun laLineaDeCorteTieneLaOrejitaEnElCentroDeAbajo() {
        val l = ScaleKeyboard.Layout(Paper.CARTA)
        val path = l.cutOutline()
        assertEquals(path.first(), path.last(), "cerrada")
        assertEquals(l.cutLeft, path.minOf { it.x }, 1e-9)
        assertEquals(l.cutRight, path.maxOf { it.x }, 1e-9)
        assertEquals(l.cutTop, path.minOf { it.y }, 1e-9)
        assertEquals(l.tabBottom, path.maxOf { it.y }, 0.01)
        // Lo que baja más allá del borde de abajo es la orejita: centrada y de 54.2 mm en la base (46 arriba; las curvas
        // de la base la abren un poco más).
        val tab = path.filter { it.y > l.cutBottom + 0.01 }
        assertEquals(l.centerX, (tab.minOf { it.x } + tab.maxOf { it.x }) / 2, 0.01)
        assertTrue(tab.maxOf { it.x } - tab.minOf { it.x } in 46.0..55.5, "${tab.maxOf { it.x } - tab.minOf { it.x }}")
        val flat = path.filter { abs(it.y - l.tabBottom) < 0.01 }
        assertTrue(flat.maxOf { it.x } - flat.minOf { it.x } in 40.0..46.0, "la parte de abajo de la orejita (sin las curvas)")
        assertEquals(ScaleKeyboard.TAB_DEPTH_MM, l.tabBottom - l.cutBottom, 1e-9)
        assertEquals(ScaleKeyboard.CUT_BOTTOM_MM, l.cutBottom - (l.gridY + ScaleKeyboard.gridH), 1e-9)
        // La línea punteada sigue toda la línea de corte.
        val d = ScaleKeyboard.dashes(path)
        val dashed = d.sumOf { (a, b) -> Math.hypot(b.x - a.x, b.y - a.y) }
        val total = path.zipWithNext().sumOf { (a, b) -> Math.hypot(b.x - a.x, b.y - a.y) }
        assertEquals(1.6 / 2.6, dashed / total, 0.02)
    }

    @Test
    fun elNombreNuncaSeSaleDeLaTecla() {
        val names = listOf("Queso de freír", "Pechuga", "Mortadela Induveca Super Especial", "Salchichón",
            "Chuletas ahumadas de cerdo sin hueso", "Jamón picado de pavo bajo en grasa extra lean", "Supercalifragilísticoespialidoso",
            "Queso amarillo", "A", "Longaniza criolla casera de Baní")
        val prices = ScaleKeyboard.priceTexts(1_234_50, "RD$")
        for ((w, h) in listOf(36f to 34f, 36f to 25f, 33f to 25f, 20f to 15f)) {
            for (n in names) {
                val l = ScaleKeyboard.fit(n, prices, w, h, m)
                assertTrue(l.lines.size in 1..3, "$n: ${l.lines}")
                assertTrue(l.size in ScaleKeyboard.NAME_MIN..ScaleKeyboard.NAME_MAX)
                l.lines.forEach { assertTrue(m.width(it, l.size, true) <= w + 1e-3, "$n se sale a lo ancho: '$it' en $w") }
                l.price?.let { assertTrue(m.width(it, l.priceSize, false) <= w + 1e-3, "precio $it en $w") }
                assertTrue(l.height <= h + 1e-3, "$n se sale a lo alto: ${l.height} de $h")
            }
        }
        // Un nombre corto queda grande y en una línea; uno largo baja de letra y usa más líneas.
        val short = ScaleKeyboard.fit("Pechuga", prices, 36f, 34f, m)
        assertEquals(listOf("Pechuga"), short.lines)
        val long = ScaleKeyboard.fit("Chuletas ahumadas de cerdo sin hueso", prices, 36f, 34f, m)
        assertTrue(long.size < short.size && long.lines.size > 1)
        // Lo que no cabe ni en la letra más chica termina en "…" y no se sale.
        val huge = ScaleKeyboard.fit("Supercalifragilísticoespialidoso Supercalifragilísticoespialidoso Supercalifragilísticoespialidoso", prices, 20f, 15f, m)
        assertTrue(huge.lines.last().endsWith("…"), huge.lines.toString())
    }

    @Test
    fun elPrecioVaConElSimboloSiCabe() {
        // Del mismo tamaño en todas las teclas, sea el nombre corto o largo.
        val a = ScaleKeyboard.fit("Pechuga", ScaleKeyboard.priceTexts(16_500, "RD$"), 36f, 34f, m)
        val b = ScaleKeyboard.fit("Jamón de pavo bajo en grasa", ScaleKeyboard.priceTexts(42_000, "RD$"), 36f, 34f, m)
        assertEquals(ScaleKeyboard.PRICE_SIZE, a.priceSize)
        assertEquals(a.priceSize, b.priceSize)
        assertEquals(listOf("RD$260.00", "260.00"), ScaleKeyboard.priceTexts(26_000, "RD$"))
        assertEquals("RD$260.00", ScaleKeyboard.fit("Queso", ScaleKeyboard.priceTexts(26_000, "RD$"), 48f, 34f, m).price)
        assertEquals("260.00", ScaleKeyboard.fit("Queso", ScaleKeyboard.priceTexts(26_000, "RD$"), 18f, 34f, m).price)
    }

    private suspend fun repo(): Repository = Repository(ServerLikePlatform(java.nio.file.Files.createTempDirectory("hoja-teclado").toFile())).also { r ->
        r.saveSettings(r.currentSettings().copy(requireCash = false).copy(scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleDecimals = 2))
        r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
        r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
    }

    /** Los productos de la hoja y la lista: los que se pesan y tienen número, por número; el que pasa de 112 va sin tecla. */
    @Test
    fun losProductosVanEnSuTecla(): Unit = runBlocking {
        val r = repo()
        fun d(name: String, price: Long, code: String, unit: String = "lb") =
            ProductDraft(null, name, "", null, null, 0, price, 10.0, 0.0, unit, true, true, null, "", scale = ScaleInfo(code, 5))
        r.saveProduct(d("Salami Induveca", 18_000, "2"))
        r.saveProduct(d("Queso de freír", 26_000, "00001"))
        r.saveProduct(d("Longaniza", 19_000, "00015"))
        r.saveProduct(d("Pavo entero", 15_000, "00150"))
        r.saveProduct(d("Sin número", 10_000, ""))
        r.saveProduct(d("Pollo por kilo", 22_046, "00016", unit = "kg"))
        r.saveProduct(ProductDraft(null, "Arroz", "746", null, null, 0, 2_500, 10.0, 0.0, "und", true, true, null, ""))
        val rows = ScaleSend.rows(r.db.productQueries.selectActive().executeAsList(), emptyMap())
        val items = ScaleKeyboard.items(rows, 5)
        assertEquals(listOf(1, 2, 15, 16, 150), items.map { it.number })
        assertEquals(listOf("00001", "00002", "00015", "00016", "00150"), items.map { it.code }, "el código de la etiqueta, con sus ceros")
        assertEquals(listOf(1, 2, 15, 16, null), items.map { it.key })
        assertEquals("Queso de freír", items[0].name, "con su acento (el nombre de Vitrina)")
        assertEquals(10_000, items[3].price, "por libra, como la cobra la báscula")
        val byKey = ScaleKeyboard.byKey(items)
        assertEquals(setOf(1, 2, 15, 16), byKey.keys)
        val c = ScaleKeyboard.cell(byKey.getValue(15).key!!)
        assertEquals(1 to 0, c.row to c.col, "la longaniza (15) va en la fila 2, columna 1")
        assertEquals(listOf("000001"), ScaleKeyboard.items(rows, 6).take(1).map { it.code })
    }
}
