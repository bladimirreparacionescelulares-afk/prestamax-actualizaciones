package com.vitrinapos.platform

import java.io.File

/**
 * La llave de la bóveda en Windows y la Mac (seguridad, fase 2). Antes estaba tal cual en un archivo junto a la base; ahora
 * se guarda protegida por el sistema (DPAPI de Windows, el Llavero de la Mac), que solo la abre el mismo usuario en el mismo
 * equipo: una copia de la carpeta o del disco ya no trae la llave.
 *
 * A prueba de fallos: la copia de antes solo se borra cuando la protegida ya abrió bien en un arranque siguiente; si el
 * sistema no deja proteger o abrir, se sigue con el archivo como antes (nunca se deja al negocio sin su llave).
 */
class VaultKeyStore(private val dir: File, private val wrapper: Wrapper?, private val tries: Int = 3, private val waitMs: Long = 1_000) {
    /** Protege y abre la llave con el sistema. */
    interface Wrapper {
        val name: String
        fun wrap(key: ByteArray): ByteArray
        fun unwrap(data: ByteArray): ByteArray
    }

    private val plain get() = File(dir, ".vault.key")
    private val wrapped get() = File(dir, ".vault.key.sys")

    fun load(): ByteArray {
        val w = wrapper
        val old = plain.takeIf { it.exists() && it.length() == 32L }?.readBytes()
        if (w != null && wrapped.exists()) {
            // Unos reintentos: el sistema puede fallar por un momento (el Llavero todavía bloqueado al encender).
            var key: ByteArray? = null
            for (i in 0 until tries) {
                key = runCatching { w.unwrap(wrapped.readBytes()) }.getOrNull()?.takeIf { it.size == 32 }
                if (key != null) break
                if (i < tries - 1) Thread.sleep(waitMs)
            }
            if (key != null) {
                // Ya abrió bien protegida (en un arranque después de crearla): se borra la copia de antes.
                if (old != null && old.contentEquals(key)) erase(plain)
                return key
            }
            // No abre (otro usuario o equipo, o el sistema falló): si está la de antes, se sigue con esa.
            if (old != null) return old
            // Sin la de antes: se guarda aparte (no se pisa) y se empieza con una llave nueva; lo que estaba protegido
            // (certificado, llave de la nube) se vuelve a poner entrando con la cuenta.
            val keep = File(dir, ".vault.key.sys.anterior")
            if (!keep.exists()) wrapped.renameTo(keep) else wrapped.delete()
        }
        val key = old ?: ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        if (w != null && runCatching { protectNow(w, key) }.getOrDefault(false)) {
            // Llave nueva: solo protegida. Llave de antes: se queda el archivo hasta comprobar en el próximo arranque.
            if (old == null) return key
        }
        if (old == null) writePrivate(plain, key)
        return key
    }

    /** Guarda la llave protegida y comprueba que abre igual. */
    private fun protectNow(w: Wrapper, key: ByteArray): Boolean {
        val data = w.wrap(key)
        if (!w.unwrap(data).contentEquals(key)) return false
        writePrivate(wrapped, data)
        return true
    }

    private fun writePrivate(f: File, bytes: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(bytes)
        runCatching { tmp.setReadable(false, false); tmp.setReadable(true, true); tmp.setWritable(false, false); tmp.setWritable(true, true) }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    private fun erase(f: File) {
        runCatching { f.writeBytes(ByteArray(f.length().toInt())) }
        f.delete()
    }

    companion object {
        /** El protector del sistema en que corre la app (null en Linux o si no hay). */
        fun systemWrapper(os: String = System.getProperty("os.name").orEmpty().lowercase()): Wrapper? = when {
            os.startsWith("windows") -> Dpapi
            os.contains("mac") -> MacKeychain
            else -> null
        }
    }

    /** DPAPI de Windows: la llave queda atada al usuario de Windows. */
    object Dpapi : Wrapper {
        override val name = "Windows"
        private val entropy = "vitrina-pos-boveda".toByteArray()
        override fun wrap(key: ByteArray): ByteArray =
            com.sun.jna.platform.win32.Crypt32Util.cryptProtectData(key, entropy, 0, "Vitrina POS", null)
        override fun unwrap(data: ByteArray): ByteArray =
            com.sun.jna.platform.win32.Crypt32Util.cryptUnprotectData(data, entropy, 0, null)
    }

    /**
     * Llavero de la Mac: la llave se guarda en el Llavero del usuario y en el archivo queda solo una marca. La llave se le pasa
     * a `security` por su entrada (no en la línea de comandos, que otros programas pueden ver).
     */
    object MacKeychain : Wrapper {
        override val name = "Mac"
        private const val SERVICE = "Vitrina POS"
        private const val ACCOUNT = "boveda"
        private val MARK = "llavero-1".toByteArray()

        override fun wrap(key: ByteArray): ByteArray {
            val hex = key.joinToString("") { "%02x".format(it) }
            val p = ProcessBuilder("/usr/bin/security", "-i").redirectErrorStream(true).start()
            p.outputStream.bufferedWriter().use { it.write("add-generic-password -U -a \"$ACCOUNT\" -s \"$SERVICE\" -w \"$hex\"\n") }
            p.inputStream.readBytes()
            if (!p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) { p.destroy(); error("El Llavero no respondió") }
            return MARK
        }

        override fun unwrap(data: ByteArray): ByteArray {
            require(data.contentEquals(MARK)) { "Marca del Llavero no válida" }
            val p = ProcessBuilder("/usr/bin/security", "find-generic-password", "-a", ACCOUNT, "-s", SERVICE, "-w").start()
            val out = p.inputStream.bufferedReader().readText().trim()
            if (!p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)) { p.destroy(); error("El Llavero no respondió") }
            require(p.exitValue() == 0 && out.length == 64) { "No está en el Llavero" }
            return ByteArray(32) { out.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }
    }
}
