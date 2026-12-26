package com.vitrinapos

import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Scale
import com.vitrinapos.data.ScaleInfo
import com.vitrinapos.data.ScaleSend
import com.vitrinapos.data.ScaleSentItem
import com.vitrinapos.data.Txp
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Las mejoras de la báscula antes de entregarla: el precio viejo en Vender, lo que cabe del nombre y "Editar en hoja". */
class BasculaMejorasTest {
    @AfterTest
    fun back() { Txp.nameMax = Txp.NAME_MAX }

    private suspend fun repo(mode: String = Scale.WEIGHT): Repository =
        Repository(ServerLikePlatform(java.nio.file.Files.createTempDirectory("bascula-mejoras").toFile())).also { r ->
            r.saveSettings(r.currentSettings().copy(requireCash = false).copy(scaleOn = true, scalePrefixes = "22", scaleCodeLen = 5, scaleDecimals = 2, scaleMode = mode,
                scaleIp = "192.168.1.150"))
            r.saveUser(null, "Juan Pérez", "2468", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectAll().executeAsList().first()
        }

    private suspend fun Repository.weighed(name: String, price: Long, code: String, unit: String = "lb"): Long =
        saveProduct(ProductDraft(null, name, "", null, null, 0, price, 10.0, 0.0, unit, true, false, null, "", scale = ScaleInfo(code, 15)))

    /** Una etiqueta: 22, el producto (5 números), el valor (5 números) y el dígito de control. */
    private fun label(item: Int, value: Int): String {
        val d12 = "22" + item.toString().padStart(5, '0') + value.toString().padStart(5, '0')
        return d12 + Scale.checkDigit(d12)
    }

    private fun Repository.sent() = db.scaleSentQueries.all().executeAsList().associateBy { it.productId }
    private fun Repository.read(code: String) = assertIs<Scale.Read.Ok>(Scale.read(code, currentSettings(), db.productQueries.selectActive().executeAsList()))

    /** Etiquetas con el peso: solo se sabe por "Precio cambió" (lo anotado en la báscula es otro precio que el de Vitrina). */
    @Test
    fun precioViejoConEtiquetasDePeso(): Unit = runBlocking {
        val r = repo()
        val queso = r.weighed("Queso de freir", 27_500, "00001")
        // Nunca se mandó desde Vitrina: no se sabe qué precio tiene la báscula (no se avisa).
        val ok = r.read(label(1, 127))
        assertEquals(1.27, ok.weight)
        assertFalse(ScaleSend.staleLabel(ok, r.sent()[queso]))
        // Se mandó a 250.00 y después cambió a 275.00: "Precio cambió", la báscula imprime el viejo.
        r.markScaleSent(listOf(ScaleSentItem(queso, "00001", "Queso de freir", 25_000, 15)))
        assertTrue(ScaleSend.staleLabel(r.read(label(1, 127)), r.sent()[queso]))
        // Ya se mandó el precio de ahora: no se avisa.
        r.markScaleSent(listOf(ScaleSentItem(queso, "00001", "Queso de freir", 27_500, 15)))
        assertFalse(ScaleSend.staleLabel(r.read(label(1, 127)), r.sent()[queso]))
        // Por kilo: se compara el precio por libra (lo que tiene la báscula).
        val kilo = r.weighed("Jamón", 66_000, "00002", unit = "kg")
        r.markScaleSent(listOf(ScaleSentItem(kilo, "00002", "Jamón", ScaleSend.lbPrice(r.productById(kilo)!!), 15)))
        assertFalse(ScaleSend.staleLabel(r.read(label(2, 100)), r.sent()[kilo]))
        r.close()
    }

    /** Etiquetas con el precio total: además, si ese total no sale con el precio de Vitrina, la báscula usó otro. */
    @Test
    fun precioViejoConEtiquetasDePrecio(): Unit = runBlocking {
        val r = repo(Scale.PRICE)
        val queso = r.weighed("Queso de freir", 27_500, "00001")
        // 0.51 lb a 275.00 = 140.25: sale con el precio de Vitrina.
        assertFalse(ScaleSend.staleLabel(r.read(label(1, 14025)), r.sent()[queso]))
        // 1.27 lb a 275.00 = 349.25 (y con medio paso de 0.005 lb: 0.515 lb = 141.63).
        assertFalse(ScaleSend.staleLabel(r.read(label(1, 34925)), r.sent()[queso]))
        assertFalse(ScaleSend.staleLabel(r.read(label(1, 14163)), r.sent()[queso]))
        // 0.51 lb a 250.00 (el precio viejo) = 127.50: con 275.00 no sale ningún peso: precio viejo, aunque nunca se anotó.
        val old = r.read(label(1, 12750))
        assertEquals(12_750, old.amount, "se cobra lo de la etiqueta, como siempre en las de precio")
        assertTrue(ScaleSend.staleLabel(old, r.sent()[queso]))
        // Un total en pesos redondos puede venir redondeado: se le da medio peso (140.00 con 275.00 está a 25 centavos de 0.51 lb).
        assertFalse(ScaleSend.staleLabel(r.read(label(1, 14000)), r.sent()[queso]))
        // "Precio cambió" también cuenta con estas etiquetas.
        r.markScaleSent(listOf(ScaleSentItem(queso, "00001", "Queso de freir", 25_000, 15)))
        assertTrue(ScaleSend.staleLabel(r.read(label(1, 14025)), r.sent()[queso]))
        assertTrue(ScaleSend.totalFits(12_750, 25_000))
        assertFalse(ScaleSend.totalFits(12_750, 27_500))
        r.close()
    }

    @Test
    fun loQueCabeDelNombreEnLaEtiqueta() {
        val short = Txp.nameFit("Queso de freir")
        assertEquals(14, short.letters); assertEquals(24, short.max); assertTrue(short.fits); assertEquals("Queso de freir", short.shown)
        // Más de 24: se corta en un espacio (sin coma ni punto al final), como se manda a la báscula.
        val long = Txp.nameFit("Queso de freir blanco tipo campesino, grande")
        assertFalse(long.fits)
        assertEquals(44, long.letters)
        assertEquals("Queso de freir blanco", long.shown)
        assertEquals(long.shown, Txp.cleanName("Queso de freir blanco tipo campesino, grande"))
        // Sin espacios donde cortar: las primeras letras.
        assertEquals("Superextralargonombrequesonoca".take(20), Txp.nameFit("Superextralargonombrequesonocabe", 20).shown)
        // Lo que cabe se ajusta en este equipo (de 8 a 36) y es lo que se manda.
        Txp.nameMax = 30
        assertEquals("Queso de freir blanco tipo", Txp.cleanName("Queso de freir blanco tipo campesino, grande"))
        assertTrue(Txp.nameFit("Queso de freir blanco tipo cam").fits)
        Txp.nameMax = 99
        assertEquals(Txp.NAME_FIELD, Txp.nameMax)
        Txp.nameMax = 2
        assertEquals(Txp.NAME_MIN, Txp.nameMax)
        // Los espacios de más no cuentan.
        assertEquals(5, Txp.nameFit("  Queso   ").letters)
    }

    /** "Editar en hoja": de lo guardado, solo los que se pesan y les cambió lo que imprime la báscula. */
    @Test
    fun editarEnHojaSabeCualesVanALaBascula(): Unit = runBlocking {
        val r = repo()
        val queso = r.weighed("Queso de freir", 27_500, "00001")
        val salami = r.weighed("Salami", 18_000, "00002")
        val arroz = r.saveProduct(ProductDraft(null, "Arroz", "", null, null, 0, 3_000, 10.0, 0.0, "und", true, true, null, ""))
        val before = listOf(queso, salami, arroz).associateWith { r.productById(it)!! }
        val after = listOf(before.getValue(queso).copy(price = 29_000), before.getValue(salami).copy(cost = 1_000), before.getValue(arroz).copy(price = 3_500))
        assertEquals(listOf(queso), ScaleSend.changedForScale(before, after))
        assertEquals(listOf(queso, salami), ScaleSend.itemsFor(r.db.productQueries.selectActive().executeAsList(), setOf(queso, salami, arroz), 5).map { it.first.product.id })
        r.close()
    }
}
