package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Scale
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleItem
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.data.Txp
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Lo que pasó con la Merkato MK-LPS1 (Rongta) en la tienda: "Traer de la báscula" con un número que en Vitrina tiene otro
 * nombre, los productos traídos que salían "Agotado" y la etiqueta 2200001001275 que cobró 1.300 lb en vez de 1.27.
 */
class BasculaTraerYVenderTest {
    private suspend fun repo(name: String, s: (AppSettings) -> AppSettings = { it }): Repository =
        Repository(ServerLikePlatform(Files.createTempDirectory(name).toFile())).also { r ->
            r.saveSettings(s(r.currentSettings().copy(requireCash = false, currencySymbol = "RD$").copy(scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleDecimals = 2)))
            r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }

    private fun ps(r: Repository) = r.db.productQueries.selectActive().executeAsList()

    /** Lo que tenía la báscula de la tienda: PLU 1 queso de freir, 2 salami y 3 jamón. */
    private val tienda = Txp.parse(Txp.write(listOf(
        ScaleItem(1, "Queso de freir", 25_000, 15), ScaleItem(2, "Salami Induveca", 17_500, 10), ScaleItem(3, "Jamón picado", 12_500, 7),
    ), "22"))

    @Test
    fun elNumeroYaExisteConOtroNombre(): Unit = runBlocking {
        val r = repo("traer-nombre")
        // En Vitrina el número 1 es "Chinese Cabbage" (del archivo de fábrica), con 20 lb, el mismo precio y los mismos días.
        val cabbage = r.saveProduct(ProductDraft(null, "Chinese Cabbage", "", null, null, 0, 25_000, 20.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00001", 15)))
        val plan = ScaleSend.importPlan(tienda.rows, ps(r))
        assertEquals(listOf(ScaleSend.ImportKind.NAME, ScaleSend.ImportKind.NEW, ScaleSend.ImportKind.NEW), plan.map { it.kind })
        assertEquals("Nombre distinto", plan[0].kind.label)
        assertTrue(plan[0].nameDiff && !plan[0].priceDiff && !plan[0].daysDiff)
        assertEquals("3 en la báscula · 2 nuevos · 1 con nombre distinto · 0 iguales", ScaleSend.importSummary(plan))
        // "Usar lo de la báscula" viene marcado: el producto toma el nombre de la báscula (la existencia no se toca).
        val res = r.importScaleItems(ScaleSend.importItems(plan, ScaleSend.defaultUseScale(plan), 5))
        assertEquals(ScaleSend.ImportResult(created = 2, updated = 1, names = 1), res)
        assertEquals("Listo: 1 producto actualizado, 2 nuevos", ScaleSend.importDoneText(res))
        val p = r.productById(cabbage)!!
        assertEquals("Queso de freir", p.name); assertEquals(25_000, p.price); assertEquals(20.0, p.stock); assertEquals(1L, p.trackStock)
        // Otra vez el mismo archivo: todo igual, nada que hacer.
        val again = ScaleSend.importPlan(tienda.rows, ps(r))
        assertTrue(again.all { it.kind == ScaleSend.ImportKind.SAME })
        assertEquals("3 en la báscula · 0 nuevos · 3 iguales", ScaleSend.importSummary(again))
        assertEquals("Listo: 0 productos actualizados, 0 nuevos", ScaleSend.importDoneText(r.importScaleItems(ScaleSend.importItems(again, ScaleSend.defaultUseScale(again), 5))))
        r.close()
    }

    @Test
    fun precioYDiasDistintos(): Unit = runBlocking {
        val r = repo("traer-precio")
        val queso = r.saveProduct(ProductDraft(null, "Queso de freir", "", null, null, 0, 26_500, 5.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00001", 10)))
        val jamon = r.saveProduct(ProductDraft(null, "Jamon de pavo", "", null, null, 0, 13_000, 5.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00003", 7)))
        val salami = r.saveProduct(ProductDraft(null, "salami induveca", "", null, null, 0, 17_500, 5.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00002", 3)))
        val plan = ScaleSend.importPlan(tienda.rows, ps(r))
        // El queso: otro precio y otros días; el salami solo otros días (las mayúsculas no cuentan); el jamón: nombre y precio.
        assertEquals(listOf(ScaleSend.ImportKind.PRICE, ScaleSend.ImportKind.DAYS, ScaleSend.ImportKind.BOTH), plan.map { it.kind })
        assertTrue(plan[0].daysDiff)
        assertEquals("3 en la báscula · 0 nuevos · 1 con nombre distinto · 2 con precio distinto · 1 con otros días · 0 iguales", ScaleSend.importSummary(plan))
        // Se quita "Usar lo de la báscula" en el jamón: ese se queda como está en Vitrina.
        val res = r.importScaleItems(ScaleSend.importItems(plan, ScaleSend.defaultUseScale(plan) - 3, 5))
        assertEquals(ScaleSend.ImportResult(created = 0, updated = 2, prices = 1), res)
        assertEquals(25_000, r.productById(queso)!!.price); assertEquals(15L, r.productById(queso)!!.shelfDays)
        assertEquals(10L, r.productById(salami)!!.shelfDays); assertEquals("salami induveca", r.productById(salami)!!.name)
        assertEquals("Jamon de pavo", r.productById(jamon)!!.name); assertEquals(13_000, r.productById(jamon)!!.price)
        r.close()
    }

    @Test
    fun loTraidoSeVendeEnseguidaAlEscanearSuEtiqueta(): Unit = runBlocking {
        val r = repo("traer-vender")
        // Dos que ya estaban en Vitrina sin existencia (los de la tienda que salían "Agotado") y uno nuevo.
        val salami = r.saveProduct(ProductDraft(null, "Salami Induveca", "", null, null, 0, 17_500, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00002", 10)))
        val plan = ScaleSend.importPlan(tienda.rows, ps(r))
        assertTrue(plan[1].noStock)
        val res = r.importScaleItems(ScaleSend.importItems(plan, ScaleSend.defaultUseScale(plan), 5))
        assertEquals(1, res.unblocked)
        assertEquals(2, res.created)
        assertEquals("Listo: 2 nuevos, 1 ya se puede vender sin existencia", ScaleSend.importDoneText(res))
        val jamon = ps(r).single { it.name == "Jamón picado" }
        assertEquals(0L, jamon.trackStock); assertEquals(0L, r.productById(salami)!!.trackStock)
        // La etiqueta del jamón (22 00003 00127 + control): 1.27 lb, y la venta pasa sin "no hay existencias" (sin permiso especial).
        val label = "2200003" + "00127"
        val code = label + Scale.checkDigit(label)
        val read = assertIs<Scale.Read.Ok>(Scale.read(code, r.currentSettings(), ps(r)))
        assertEquals(1.27, read.weight)
        if (r.openCash.value == null && r.db.cashSessionQueries.selectOpen(r.deviceId).executeAsOneOrNull() == null) r.openCashSession(0)
        val sale = r.recordSale(listOf(read.line), null, 0, PaymentMethods.CASH, 20_000, null, allowNoStock = false)
        assertTrue(sale > 0)
        // Sin "vender sin existencias", uno que sí cuenta existencia y no tiene se rechaza igual que cualquier producto.
        val pollo = r.saveProduct(ProductDraft(null, "Pollo", "", null, null, 0, 6_700, 0.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00009", 3)))
        val pl = "2200009" + "00200"
        val pr = assertIs<Scale.Read.Ok>(Scale.read(pl + Scale.checkDigit(pl), r.currentSettings(), ps(r)))
        assertEquals(pollo, pr.product.id)
        assertFailsWith<RuleException> { r.recordSale(listOf(pr.line), null, 0, PaymentMethods.CASH, 20_000, null, allowNoStock = false) }
        // Con el permiso (o el administrador con "puede vender sin existencias"), pasa.
        assertTrue(r.recordSale(listOf(pr.line), null, 0, PaymentMethods.CASH, 20_000, null, allowNoStock = true) > 0)
        r.close()
    }

    /** 22 00001 00127 5: prefijo 22, producto 1, 1.27 lb (la báscula imprime 2 decimales). */
    @Test
    fun laEtiquetaDeLaTiendaPesa127(): Unit = runBlocking {
        val r = repo("etiqueta-127")
        val queso = r.saveProduct(ProductDraft(null, "Queso de freir", "", null, null, 0, 25_000, 0.0, 0.0, "lb", true, false, null, "", scale = ScaleInfo("00001", 15)))
        val code = "2200001001275"
        assertEquals(5, Scale.checkDigit(code.take(12)))
        assertTrue(Scale.looksLikeLabel(code))
        val ok = assertIs<Scale.Read.Ok>(Scale.read(code, r.currentSettings(), ps(r)))
        assertEquals(queso, ok.product.id)
        assertEquals(1.27, ok.weight)
        assertEquals(31_750, ok.amount, "1.27 × 250.00 = 317.50 (no 1.300 × 250 = 325.00)")
        assertEquals(1.27, ok.line.qty)
        // Con los ajustes de fábrica (3 decimales) la misma etiqueta da 0.127: por eso la caja se ajusta para esta báscula.
        val def = r.currentSettings().copy(scaleDecimals = 3)
        assertEquals(0.127, (Scale.read(code, def, ps(r)) as Scale.Read.Ok).weight)
        assertFalse(ScaleSend.readsLabels(def))
        assertTrue(ScaleSend.labelsMismatch(def).single().contains("3 decimales"))
        r.close()
    }

    /** La etiqueta va antes que el código exacto cuando el producto se pesa (la etiqueta se guardó como su código). */
    @Test
    fun etiquetaAntesQueElCodigoGuardado(): Unit = runBlocking {
        val r = repo("etiqueta-codigo")
        val code = "2200001001275"
        // "Escanear y crear" (o "Crear" desde Vender) guardó la etiqueta como código del producto.
        val queso = r.saveProduct(ProductDraft(null, "Queso de freir", code, null, null, 0, 25_000, 0.0, 0.0, "lb", true, false, null, "", scale = ScaleInfo("00001", 15)))
        val p = r.productById(queso)!!
        assertTrue(Scale.codeIsLabel(p))
        val exact = r.productForCode(code, ps(r))
        assertEquals(queso, exact?.id)
        // Se lee el peso de la etiqueta, no se cobra 1 libra.
        val ok = assertIs<Scale.Read.Ok>(Scale.readScan(code, r.currentSettings(), ps(r), exact))
        assertEquals(1.27, ok.weight)
        // Sin la caja ajustada (sin leer etiquetas), se avisa en vez de agregar 1 lb.
        val off = r.currentSettings().copy(scaleOn = false)
        val bad = assertIs<Scale.Read.Bad>(Scale.readScan(code, off, ps(r), exact))
        assertTrue(bad.message.contains("etiqueta de la báscula") && bad.message.contains("Queso de freir"), bad.message)
        // Un producto que no se pesa con un código de la tienda que empieza con 22: se vende por su código, como siempre.
        val caja = r.saveProduct(ProductDraft(null, "Caja de galletas", "CAJA-1", null, null, 0, 9_000, 5.0, 0.0, "und", true, true, null, ""))
        assertEquals(Scale.Read.NotScale, Scale.readScan(code, r.currentSettings(), ps(r), r.productById(caja)))
        // Un código interno de Vitrina (20 + números al azar) en un producto por peso: se vende ese producto, aunque la caja
        // también lea etiquetas que empiezan con 20 (el número de báscula de la etiqueta no es el suyo).
        val body = "200797802517"
        val internal = body + Scale.checkDigit(body)
        val pollo = r.productById(r.saveProduct(ProductDraft(null, "Pollo entero", internal, null, null, 0, 6_700, 5.0, 0.0, "lb", true, true, null, "", scale = ScaleInfo("00005", 3))))!!
        assertFalse(Scale.codeIsLabel(pollo))
        val s20 = r.currentSettings().copy(scalePrefixes = "20,22")
        assertEquals(Scale.Read.NotScale, Scale.readScan(internal, s20, ps(r), pollo))
        assertEquals(Scale.Read.NotScale, Scale.readScan(internal, off, ps(r), pollo))
        // Un código cualquiera (no de báscula) con un producto por peso: el código, como siempre.
        assertEquals(Scale.Read.NotScale, Scale.readScan("7460170303012", r.currentSettings(), ps(r), p.copy(code = "7460170303012")))
        // Sin producto con ese código y la caja sin leer etiquetas: se avisa (no se ofrece crear un producto con la etiqueta).
        val other = "2200001" + "00300"
        assertIs<Scale.Read.Bad>(Scale.readScan(other + Scale.checkDigit(other), off, ps(r), null))
        // Y si el número no es de ningún producto por peso, es un código como cualquier otro.
        val none = "2200077" + "00300"
        assertEquals(Scale.Read.NotScale, Scale.readScan(none + Scale.checkDigit(none), off, ps(r), null))
        r.close()
    }

    @Test
    fun ajustarLaCajaSolaSoloSiEsSeguro() {
        val d = AppSettings()
        // De fábrica (nunca leyó etiquetas): se ajusta sola, con el 22 primero.
        val auto = ScaleSend.autoLabels(d)!!
        assertTrue(ScaleSend.readsLabels(auto))
        assertEquals("22,20", auto.scalePrefixes)
        assertEquals(2, auto.scaleDecimals)
        // Ya lee bien: nada que hacer.
        assertNull(ScaleSend.autoLabels(auto))
        // Lee etiquetas con lo que vino (3 decimales, prefijo 20): se ajusta y se agrega el 22.
        val on = d.copy(scaleOn = true)
        assertEquals("20,22", ScaleSend.autoLabels(on)!!.scalePrefixes)
        // Alguien escogió otra cosa a mano (kilos, código de 4): no se toca sola, solo se avisa.
        assertNull(ScaleSend.autoLabels(d.copy(scaleOn = true, scaleUnit = "kg")))
        assertNull(ScaleSend.autoLabels(d.copy(scaleOn = true, scaleCodeLen = 4)))
        assertEquals(listOf("pesa en kg (son libras)", "el peso con 3 decimales (son 2)", "no lee las que empiezan con 22").sorted(),
            ScaleSend.labelsMismatch(d.copy(scaleOn = true, scaleUnit = "kg")).sorted())
    }
}
