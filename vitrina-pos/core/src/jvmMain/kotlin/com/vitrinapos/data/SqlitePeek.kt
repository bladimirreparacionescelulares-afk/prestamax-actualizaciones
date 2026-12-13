package com.vitrinapos.data

import java.io.File
import java.sql.DriverManager

/**
 * Computadora: lee la versión del esquema y la versión más nueva de la app que abrió la base, con una conexión de solo
 * lectura (no pone al día nada ni cambia el modo del diario). Si no se puede abrir así, se lee la cabecera del archivo.
 * null si no hay base todavía.
 */
fun peekSqliteFile(file: File): DbPeek? {
    if (!file.isFile || file.length() == 0L) return null
    return runCatching {
        // open_mode 1 = SQLITE_OPEN_READONLY (sin crear ni escribir nada).
        val props = java.util.Properties().apply { put("open_mode", "1") }
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}", props).use { c ->
            val version = c.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { if (it.next()) it.getLong(1) else 0L } }
            // Una base de antes de esta protección (o recién creada) puede no tener la tabla meta: se toma como "sin anotar".
            val max = runCatching {
                c.prepareStatement("SELECT content FROM meta WHERE key = ?").use { st ->
                    st.setString(1, DataGuard.MAX)
                    st.executeQuery().use { if (it.next()) it.getString(1) else null }
                }
            }.getOrNull()
            DbPeek(version, max)
        }
    }.getOrElse { DataGuard.headerUserVersion(file)?.let { DbPeek(it, null) } }
}
