package com.vitrinapos

import com.vitrinapos.data.CodeLink
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.OfflineQueue
import com.vitrinapos.data.Pack
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "No conozco este código" (Vender): el código escaneado queda guardado en el producto que se eligió. */
class CodigoDesconocidoTest {
    private val internal = "2001234567893"

    @Test
    fun comoQuedanLosCodigos() {
        assertTrue(CodeLink.isInternal(internal))
        assertFalse(CodeLink.isInternal("7460170303012"), "un código de barras de fábrica no es interno")
        assertFalse(CodeLink.isInternal("2001234567890"), "con el dígito de control malo no es el del programa")
        // Sin código: el escaneado pasa a ser su código.
        assertEquals(CodeLink.Result("7460170303012", "", changed = true, asExtra = false), CodeLink.add("", "", "7460170303012"))
        // Con el interno del programa: el escaneado es el código y el interno sigue sirviendo (etiquetas ya impresas).
        assertEquals(CodeLink.Result("7460170303012", internal, changed = true, asExtra = false), CodeLink.add(internal, "", " 7460170303012 "))
        // Con un código de barras de verdad: se agrega como otro código, nunca se borra el que tenía.
        assertEquals(CodeLink.Result("7461111111116", "A1,7460170303012", changed = true, asExtra = true), CodeLink.add("7461111111116", "A1", "7460170303012"))
        // Ya lo tenía: no cambia nada.
        assertFalse(CodeLink.add("7461111111116", "7460170303012", "7460170303012").changed)
        assertFalse(CodeLink.add("ABC", "", "abc").changed)
        // Lo que no sirve como código y lo que parece un código escrito a mano en el buscador.
        assertFalse(CodeLink.valid("12 34")); assertFalse(CodeLink.valid("12,34")); assertFalse(CodeLink.valid(" "))
        assertTrue(CodeLink.looksLikeCode("7460170303012")); assertFalse(CodeLink.looksLikeCode("arroz")); assertFalse(CodeLink.looksLikeCode("7up"))
    }

    @Test
    fun guardarElCodigoEnElProducto(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("codigo-desconocido").toFile()))
        fun d(name: String, code: String) = ProductDraft(null, name, code, null, null, 1_000, 2_500, 10.0, 0.0, "und", true, true, null, "")
        // Sin código escrito, el programa le pone el interno (200…): cuenta como "sin código de barras".
        val menta = r.saveProduct(d("Menta Halls", ""))
        val leche = r.saveProduct(d("Leche Rica 1 L", "7461111111116"))
        val galleta = r.saveProduct(d("Galleta Club", "7462222222225").copy(packs = listOf(Pack("Caja", 12.0, 25_000, code = "7463333333334"))))
        val mentaCode = r.productById(menta)!!.code
        assertTrue(CodeLink.isInternal(mentaCode), "el programa le puso su código interno: $mentaCode")
        assertTrue(CodeLink.noBarcode(r.productById(menta)!!)); assertFalse(CodeLink.noBarcode(r.productById(leche)!!))
        // La lista: primero los que no tienen código de barras.
        assertEquals(listOf("Menta Halls", "Galleta Club", "Leche Rica 1 L"), CodeLink.candidates(r.db.productQueries.selectActive().executeAsList()).map { it.name })

        // Sin código de barras: el escaneado queda como su código y el interno sigue sirviendo.
        assertEquals("main", r.addProductCode(menta, "7469999999993"))
        r.productById(menta)!!.let { assertEquals("7469999999993", it.code); assertEquals(mentaCode, it.altCodes) }
        assertEquals(menta, r.productForCode("7469999999993", r.db.productQueries.selectActive().executeAsList())?.id, "la próxima vez entra directo")
        assertEquals(menta, r.productForCode(mentaCode, r.db.productQueries.selectActive().executeAsList())?.id)
        // Otra vez el mismo: no cambia nada.
        assertEquals("same", r.addProductCode(menta, "7469999999993"))
        // Con un código de verdad: se agrega como otro código y los dos sirven.
        assertEquals("extra", r.addProductCode(leche, "7468888888884"))
        r.productById(leche)!!.let { assertEquals("7461111111116", it.code); assertEquals("7468888888884", it.altCodes) }
        // Nunca uno que ya es de otro producto (su código, otro código o el de una presentación).
        assertFailsWith<RuleException> { r.addProductCode(galleta, "7469999999993") }.let { assertTrue(it.message!!.contains("Menta Halls"), it.message) }
        assertFailsWith<RuleException> { r.addProductCode(galleta, "7468888888884") }
        assertFailsWith<RuleException> { r.addProductCode(leche, "7463333333334") }.let { assertTrue(it.message!!.contains("presentación"), it.message) }
        assertFailsWith<RuleException> { r.addProductCode(leche, "12 34") }
        // Queda anotado en la actividad.
        assertNotNull(r.activity(0, Long.MAX_VALUE).firstOrNull { it.action == "Le puso un código" && it.detail.contains("7468888888884") })
        r.close()
    }

    @Test
    fun permisosYColaSinInternet(): Unit = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("codigo-desconocido-permisos").toFile()))
        r.saveUser(null, "Juan", "1111", Roles.ADMIN, true)
        val ana = r.saveUser(null, "Ana", "2222", Roles.SELLER, true)
        val users = r.db.appUserQueries.selectAll().executeAsList()
        val op = Op.AddProductCode(1, "7469999999993")
        // Quien vende sin permiso para editar productos no guarda el código (lo vende nada más).
        assertNotNull(OpRules.deny(op, users.first { it.id == ana }))
        assertNull(OpRules.deny(op, users.first { it.name == "Juan" }))
        // Sin internet espera en la cola, como cambiar un producto.
        assertTrue(OfflineQueue.allowed(op))
        assertEquals("Juan", (OpRules.stamp(op, users.first { it.name == "Juan" }, "caja") as Op.AddProductCode).user)
        r.close()
    }
}
