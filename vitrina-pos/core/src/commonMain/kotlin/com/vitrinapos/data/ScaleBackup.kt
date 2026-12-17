package com.vitrinapos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

// ================= Copias de la báscula (antes de "Reemplazar todo") =================
//
// Antes de reemplazar todo, Vitrina lee la tabla de productos de la báscula y sus 3 páginas de teclas, tal cual (byte por
// byte), y las guarda en ESTE equipo (no van a la nube). "Devolver la báscula a como estaba" las manda otra vez igual.

/**
 * Lo que tenía la báscula: [slots] = sus lugares en orden, cada uno sus 124 bytes en hex (null = vacío); [keys] = sus 3
 * páginas de teclas en hex (null si la báscula no dejó leerlas: al devolver se arman con la tabla). [takenAt]: cuándo.
 */
@Serializable
data class ScaleBackup(val takenAt: Long, val ip: String, val slots: List<String?>, val keys: List<String>? = null) {
    /** Los lugares tal cual, 124 bytes cada uno (null = vacío). */
    fun slotBytes(): List<ByteArray?> = slots.map { it?.let(::unhex) }

    fun keyBytes(): List<ByteArray>? = keys?.map(::unhex)

    /** Los productos de la copia, leídos como los lee Vitrina. */
    fun rows(): List<Txp.Row> = slotBytes().mapNotNull { r -> r?.takeUnless(Rongta::emptySlot)?.let { Rongta.parseRecord(it, 0) } }

    val count: Int get() = slots.count { it != null }

    /** La misma tabla y las mismas teclas (para no guardar dos copias iguales seguidas). */
    fun sameAs(o: ScaleBackup): Boolean = slots == o.slots && keys == o.keys

    companion object {
        fun of(takenAt: Long, ip: String, slots: List<ByteArray?>, keys: List<ByteArray>?): ScaleBackup =
            ScaleBackup(takenAt, ip, slots.map { r -> r?.takeUnless(Rongta::emptySlot)?.let(::hex) }.dropLastWhile { it == null },
                keys?.map { hex(it.copyOf(Rongta.BODY)) })

        fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { i -> s.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }
}

/** Las copias guardadas en [dir] (una por archivo), las más nuevas primero; se quedan las últimas [KEEP]. */
class ScaleBackups(val dir: File) {
    companion object {
        const val KEEP = 5
        private val json = Json { ignoreUnknownKeys = true }
        private const val PREFIX = "copia-"
    }

    private fun files(): List<File> = dir.listFiles { f -> f.isFile && f.name.startsWith(PREFIX) && f.name.endsWith(".json") }.orEmpty()
        .sortedByDescending { it.name.removePrefix(PREFIX).removeSuffix(".json").toLongOrNull() ?: 0L }

    /** Las copias, la más nueva primero (las que no se pueden leer se saltan). */
    fun list(): List<ScaleBackup> = files().mapNotNull { f -> runCatching { json.decodeFromString(ScaleBackup.serializer(), f.readText()) }.getOrNull() }

    /**
     * Guarda la copia y deja solo las últimas [KEEP]. Si es igual a la más nueva, solo se le pone la hora nueva (así
     * reemplazar dos veces seguidas no llena la lista de copias iguales).
     */
    fun save(b: ScaleBackup) {
        dir.mkdirs()
        val newest = files().firstOrNull()
        if (newest != null && runCatching { json.decodeFromString(ScaleBackup.serializer(), newest.readText()) }.getOrNull()?.sameAs(b) == true) newest.delete()
        val f = File(dir, "$PREFIX${b.takenAt}.json")
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(json.encodeToString(ScaleBackup.serializer(), b))
        if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
        files().drop(KEEP).forEach { it.delete() }
    }
}
