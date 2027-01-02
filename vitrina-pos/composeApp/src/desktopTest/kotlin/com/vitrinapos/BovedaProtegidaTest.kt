package com.vitrinapos

import com.vitrinapos.platform.VaultKeyStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** La llave de la bóveda protegida por el sistema (seguridad, fase 2), a prueba de fallos. */
class BovedaProtegidaTest {
    /** Un "sistema" de mentira: protege con XOR y se puede romper a propósito. */
    private class Fake(var broken: Boolean = false, val salt: Byte = 0x5A) : VaultKeyStore.Wrapper {
        override val name = "prueba"
        override fun wrap(key: ByteArray): ByteArray { check(!broken); return key.map { (it.toInt() xor salt.toInt()).toByte() }.toByteArray() + salt }
        override fun unwrap(data: ByteArray): ByteArray { check(!broken && data.last() == salt); return data.dropLast(1).map { (it.toInt() xor salt.toInt()).toByte() }.toByteArray() }
    }

    private fun dir() = Files.createTempDirectory("boveda").toFile()

    @Test
    fun equipoNuevoSoloGuardaLaProtegida() {
        val d = dir()
        val k = VaultKeyStore(d, Fake()).load()
        assertFalse(File(d, ".vault.key").exists(), "la llave no queda tal cual en la carpeta")
        assertTrue(File(d, ".vault.key.sys").exists())
        assertContentEquals(k, VaultKeyStore(d, Fake()).load(), "al abrir de nuevo es la misma")
    }

    @Test
    fun alActualizarLaDeAntesSeBorraDespuesDeComprobar() {
        val d = dir()
        val old = VaultKeyStore(d, null).load() // como estaba: el archivo tal cual
        assertTrue(File(d, ".vault.key").exists())
        // Primer arranque con la versión nueva: misma llave, se crea la protegida y la de antes se queda (por si acaso).
        assertContentEquals(old, VaultKeyStore(d, Fake()).load())
        assertTrue(File(d, ".vault.key").exists() && File(d, ".vault.key.sys").exists())
        // Siguiente arranque: la protegida abre bien → se borra la de antes.
        assertContentEquals(old, VaultKeyStore(d, Fake()).load())
        assertFalse(File(d, ".vault.key").exists())
        assertContentEquals(old, VaultKeyStore(d, Fake()).load())
    }

    @Test
    fun siElSistemaFallaSigueComoAntes() {
        val d = dir()
        val old = VaultKeyStore(d, null).load()
        assertContentEquals(old, VaultKeyStore(d, Fake(broken = true), waitMs = 1).load(), "no se pierde la llave")
        assertTrue(File(d, ".vault.key").exists())
        // Protegida creada, pero después el sistema no la abre: se sigue con la de antes (todavía no se había borrado).
        VaultKeyStore(d, Fake()).load()
        assertContentEquals(old, VaultKeyStore(d, Fake(broken = true), waitMs = 1).load())
        // Equipo nuevo con el sistema roto: guarda el archivo como antes.
        val d2 = dir()
        val k = VaultKeyStore(d2, Fake(broken = true), waitMs = 1).load()
        assertContentEquals(k, VaultKeyStore(d2, null).load())
    }

    @Test
    fun unaCopiaDeLaCarpetaEnOtroEquipoNoTraeLaLlave() {
        val d = dir()
        val k = VaultKeyStore(d, Fake(salt = 0x11)).load()
        // Otro usuario/equipo: su sistema no abre la protegida (y no hay copia tal cual) → llave nueva, no la de aquí.
        val other = VaultKeyStore(d, Fake(salt = 0x22), waitMs = 1).load()
        assertFalse(k.contentEquals(other))
        // La protegida de antes no se pisa: queda aparte.
        assertContentEquals(k, Fake(salt = 0x11).unwrap(File(d, ".vault.key.sys.anterior").readBytes()))
    }
}
