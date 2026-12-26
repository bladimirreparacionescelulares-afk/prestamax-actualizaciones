package com.vitrinapos.data

import com.vitrinapos.AppInfo
import com.vitrinapos.db.VitrinaDb
import com.vitrinapos.platform.CorePlatform
import java.io.File

/**
 * Lo que se lee de la base sin abrirla de verdad (sin poner al día su esquema ni escribir nada).
 * [userVersion]: versión del esquema guardada en el archivo (PRAGMA user_version).
 * [appVersionMax]: la versión más nueva de la app que abrió esta base (null si ninguna lo anotó todavía).
 */
data class DbPeek(val userVersion: Long, val appVersionMax: String?)

/**
 * Esta base la abrió una versión más nueva de la app (alguien instaló un instalador viejo encima). No se usa: ni se pone
 * al día ni se escribe. [newer]: la versión que la abrió (null si no se sabe: una versión de antes de esta protección
 * que ya cambió el esquema). [running]: la versión que está corriendo.
 */
class NewerDataException(val newer: String?, val running: String = AppInfo.VERSION) :
    IllegalStateException("Los datos los abrió Vitrina POS ${newer ?: "más nueva"}; esta es la $running, más vieja: no se abren para no dañarlos.")

/**
 * Protección contra volver a una versión vieja (instalar un instalador viejo encima de uno nuevo).
 *
 * Cada vez que la app abre la base anota en "meta" la versión más nueva que la abrió ([MAX]), la última ([LAST]) y
 * cuándo ([LAST_AT]). Antes de abrirla (antes de poner al día el esquema) se lee eso sin escribir nada: si la anotada
 * es más nueva que la que corre, o si el esquema del archivo es más nuevo que el que esta versión conoce (versiones de
 * antes de esta protección), la base no se abre.
 */
object DataGuard {
    const val MAX = "appVersionMax"
    const val LAST = "appVersionLast"
    const val LAST_AT = "appVersionLastAt"

    /** Por qué no se puede abrir lo que dice [peek] con esta versión; null si se puede (o si no hay base todavía). */
    fun verdict(peek: DbPeek?, schemaVersion: Long = VitrinaDb.Schema.version, running: String = AppInfo.VERSION): NewerDataException? {
        peek ?: return null
        val max = peek.appVersionMax?.trim()?.takeIf { MinVersion.valid(it) }
        if (max != null && MinVersion.compare(max, running) > 0) return NewerDataException(max, running)
        if (peek.userVersion > schemaVersion) return NewerDataException(null, running)
        return null
    }

    /** Lanza [NewerDataException] si la base de [platform] no se debe abrir con esta versión. Se llama antes de crear el controlador. */
    fun check(platform: CorePlatform, file: File = platform.databaseFile) {
        if (!platform.guardsAppVersion) return
        verdict(platform.peekDatabase(file))?.let { throw it }
    }

    /** Anota en la base abierta que esta versión la abrió (la más nueva queda como está si ya era mayor). */
    fun stamp(repo: Repository, running: String = AppInfo.VERSION, now: Long = Time.now()) {
        val stored = repo.metaGet(MAX)?.takeIf { MinVersion.valid(it) }
        if (stored == null || MinVersion.compare(running, stored) > 0) repo.metaPut(MAX, running)
        if (repo.metaGet(LAST) != running) repo.metaPut(LAST, running)
        repo.metaPut(LAST_AT, now.toString())
    }

    /**
     * Versión del esquema leída de la cabecera del archivo (bytes 60-63), sin abrirlo con SQLite. Sirve cuando no se pudo
     * abrir en solo lectura; null si no es una base SQLite.
     */
    fun headerUserVersion(file: File): Long? = runCatching {
        if (!file.isFile || file.length() < 100) return null
        val h = file.inputStream().use { it.readNBytes(100) }
        if (String(h, 0, 15, Charsets.US_ASCII) != "SQLite format 3") return null
        ((h[60].toLong() and 0xFF) shl 24) or ((h[61].toLong() and 0xFF) shl 16) or ((h[62].toLong() and 0xFF) shl 8) or (h[63].toLong() and 0xFF)
    }.getOrNull()
}
