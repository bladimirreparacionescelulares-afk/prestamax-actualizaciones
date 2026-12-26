package com.vitrinapos.server

import com.vitrinapos.net.*
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.vitrinapos.data.Repository
import com.vitrinapos.db.VitrinaDb
import com.vitrinapos.platform.CorePlatform
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.slf4j.LoggerFactory
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Properties
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.imageio.ImageIO

/** El "equipo" de un negocio dentro del servidor: su carpeta, su base y la llave maestra del servidor. */
class ServerPlatform(override val dataDir: File, private val masterKey: ByteArray) : CorePlatform {
    override val platformName = "Servidor"
    override val defaultDeviceName = "Nube"
    override fun setNetworkActive(active: Boolean) {}
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val databaseFile = File(dataDir, "negocio.db")

    init { dataDir.mkdirs() }

    override fun createDriver(): SqlDriver =
        com.vitrinapos.data.pooledSqlite("jdbc:sqlite:${databaseFile.path}", Properties().apply {
            put("journal_mode", "WAL"); put("busy_timeout", "8000")
            // Caché de páginas de unos 2 MB por conexión (fuera de la memoria de Java): con muchos negocios abiertos, se nota.
            put("cache_size", "-2000")
        }, VitrinaDb.Schema)

    override fun saveCompressedJpeg(src: File, dest: File, maxSide: Int, quality: Int): Boolean = runCatching {
        val img = ImageIO.read(src) ?: return false
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(img.width, img.height))
        val w = (img.width * scale).toInt().coerceAtLeast(1); val h = (img.height * scale).toInt().coerceAtLeast(1)
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        out.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(img, 0, 0, w, h, null); dispose()
        }
        ImageIO.write(out, "jpg", dest)
    }.getOrDefault(false)

    // El certificado de facturación de cada negocio se guarda cifrado con la llave maestra del servidor.
    override fun protect(data: ByteArray): ByteArray = seal(masterKey, data)

    override fun unprotect(data: ByteArray): ByteArray = open(masterKey, data)

    companion object {
        /** Cifra con la llave maestra (AES-GCM): también la clave de la tarjeta guardada para renovar el plan. */
        fun seal(masterKey: ByteArray, data: ByteArray): ByteArray {
            val iv = Secure.bytes(12)
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(masterKey, "AES"), GCMParameterSpec(128, iv)) }
            return iv + c.doFinal(data)
        }

        fun open(masterKey: ByteArray, data: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(masterKey, "AES"), GCMParameterSpec(128, data, 0, 12)) }
            return c.doFinal(data, 12, data.size - 12)
        }
    }
}

/** Abre (y mantiene abiertas) las bases de los negocios. Cada negocio, su propia carpeta. */
class Tenants(private val root: File, private val masterKey: ByteArray, private val maxOpen: Int = 200) : AutoCloseable {
    private val log = LoggerFactory.getLogger("negocios")
    /** Bases abiertas, la menos usada primero. Se cierran las que sobran (y no están en uso) al abrir otra. */
    private val open = LinkedHashMap<Long, Repository>(16, 0.75f, true)
    /** Cuántos trabajos usan cada base ahora (el envío a la DGII): esas no se cierran. */
    private val pins = HashMap<Long, Int>()
    /** Un candado por negocio para abrir su base: abrir uno grande no detiene a los demás (2.7d). */
    private val opening = java.util.concurrent.ConcurrentHashMap<Long, Any>()

    fun dir(businessId: Long) = File(root, "negocio-$businessId")
    fun exists(businessId: Long) = File(dir(businessId), "negocio.db").exists()

    /**
     * Al abrir la base de un negocio (las pruebas lo usan para poner una DGII simulada).
     * El envío a la DGII ya no corre por negocio: lo hace [FiscalDispatcher] para todos (2.7d).
     */
    var onOpen: (Long, Repository) -> Unit = { _, _ -> }

    /** El negocio de una base abierta (null si ya se cerró). */
    fun idOf(r: Repository): Long? = synchronized(open) { open.entries.firstOrNull { it.value === r }?.key }

    /** La base del negocio (se crea la primera vez). */
    fun repo(businessId: Long): Repository {
        synchronized(open) { open[businessId]?.let { return it } }
        // Se abre fuera del candado general: solo espera quien pide este mismo negocio.
        synchronized(lockOf(businessId)) {
            synchronized(open) { open[businessId]?.let { return it } }
            val r = Repository(ServerPlatform(dir(businessId), masterKey), keepLists = false)
            runCatching { onOpen(businessId, r) }
            val extra = synchronized(open) {
                open[businessId] = r
                evict()
            }
            closeAll(extra)
            return r
        }
    }

    /**
     * Saca las bases menos usadas que sobran, sin tocar las que están en uso, y las devuelve para cerrarlas
     * fuera del candado general (cerrar una base grande no detiene a los demás negocios).
     */
    private fun evict(): List<Repository> {
        if (open.size <= maxOpen) return emptyList()
        val out = mutableListOf<Repository>()
        val it = open.entries.iterator()
        while (open.size > maxOpen && it.hasNext()) {
            val e = it.next()
            if ((pins[e.key] ?: 0) > 0) continue
            out += e.value
            it.remove()
        }
        return out
    }

    private fun closeAll(list: List<Repository>) = list.forEach { runCatching { it.close() } }

    /** El candado de un negocio: abrirlo, restaurarlo o reemplazar su base (solo espera quien pide ese mismo negocio). */
    private fun lockOf(businessId: Long): Any = opening.computeIfAbsent(businessId) { Any() }

    /**
     * Saca la base del negocio de las abiertas y la cierra. Se cierra fuera del candado general: cerrar espera a que
     * termine lo que esa base estaba guardando, y mientras tanto los demás negocios siguen trabajando (incidente del 11/12).
     */
    private fun closeOpen(businessId: Long) { synchronized(open) { open.remove(businessId) }?.let { runCatching { it.close() } } }

    /** Usa la base del negocio sin que se cierre mientras tanto (el envío a la DGII). */
    fun <T> use(businessId: Long, block: (Repository) -> T): T {
        synchronized(open) { pins[businessId] = (pins[businessId] ?: 0) + 1 }
        try {
            return block(repo(businessId))
        } finally {
            val extra = synchronized(open) {
                val n = (pins[businessId] ?: 1) - 1
                if (n <= 0) pins.remove(businessId) else pins[businessId] = n
                evict()
            }
            closeAll(extra)
        }
    }

    /** Cuántas bases hay abiertas ahora. */
    fun openCount(): Int = synchronized(open) { open.size }

    /** ¿Este hilo tiene tomado el candado de escritura de la base de algún negocio? (nunca se llama a un banco así). */
    fun holdsWriteLock(): Boolean = synchronized(open) { open.values.toList() }.any { Thread.holdsLock(it.writeLock) }

    /**
     * Aparta la base de un negocio que se borró desde el panel: se cierra y su carpeta pasa a "borrado-negocio-ID-fecha"
     * (no se pierde: si fue un error, se puede devolver a mano).
     */
    fun retire(businessId: Long) = synchronized(lockOf(businessId)) {
        closeOpen(businessId)
        val d = dir(businessId)
        if (d.exists()) {
            val stamp = java.time.LocalDateTime.now(ZONE).format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
            if (!d.renameTo(File(root, "borrado-negocio-$businessId-$stamp"))) log.warn("No se pudo apartar la carpeta del negocio {}", businessId)
        }
    }

    // ---------- Envío a la DGII pendiente (2.7d) ----------
    // Un archivo en la carpeta del negocio dice que tiene algo para la DGII. Sobrevive a cerrar la base y a reiniciar el servidor.

    private fun marker(businessId: Long) = File(dir(businessId), "dgii.pendiente")

    /** Anota que el negocio tiene (o puede tener) algo para la DGII. */
    fun markFiscal(businessId: Long) {
        val f = marker(businessId)
        if (!f.exists()) runCatching { f.parentFile.mkdirs(); f.writeText(System.currentTimeMillis().toString()) }
    }

    fun clearFiscal(businessId: Long) { marker(businessId).delete() }

    /** Negocios con algo pendiente para la DGII. */
    fun fiscalMarked(): List<Long> =
        root.listFiles()?.filter { it.isDirectory && it.name.startsWith("negocio-") && File(it, "dgii.pendiente").exists() }
            ?.mapNotNull { it.name.removePrefix("negocio-").toLongOrNull() } ?: emptyList()

    override fun close() {
        // Se sacan todas de una vez y se cierran fuera del candado general.
        val all = synchronized(open) { open.values.toList().also { open.clear() } }
        closeAll(all)
    }

    /** ¿El negocio está recién creado (sin productos ni ventas)? Solo entonces se puede reemplazar con los datos de un equipo. */
    fun isFresh(businessId: Long): Boolean {
        val r = repo(businessId)
        return r.db.saleQueries.selectRecent(1).executeAsList().isEmpty() && r.db.productQueries.selectActive().executeAsList().isEmpty()
    }

    /**
     * "Pasar mis datos a la nube": reemplaza la base del negocio por la que sube un equipo.
     * Se revisa que sea una base de Vitrina POS, se pone al día su esquema, se quita lo propio de aquel equipo
     * y se anota cada fila para que los equipos de la nube la reciban.
     */
    fun replaceWith(businessId: Long, upload: File) {
        val head = upload.inputStream().use { it.readNBytes(16) }
        require(upload.length() > 100 && String(head, 0, 15, Charsets.US_ASCII) == "SQLite format 3") { "El archivo no es una base de Vitrina POS" }
        val dir = dir(businessId).apply { mkdirs() }
        val tmp = File(dir, "subida.db")
        if (upload.absoluteFile != tmp.absoluteFile) { upload.copyTo(tmp, overwrite = true) }
        try {
            JdbcSqliteDriver("jdbc:sqlite:${tmp.path}", Properties(), VitrinaDb.Schema).use { d ->
                fun run(sql: String) = d.execute(null, sql, 0)
                // Un archivo subido no trae instrucciones propias: se quitan sus disparadores y vistas (la app pone los suyos).
                run("PRAGMA trusted_schema = OFF")
                val ok = d.executeQuery(null, "PRAGMA integrity_check", { c -> c.next(); QueryResult.Value(c.getString(0)) }, 0).value
                require(ok == "ok") { "el archivo está dañado" }
                val extra = d.executeQuery(null, "SELECT type, name FROM sqlite_master WHERE type IN ('trigger', 'view')", { c ->
                    val out = mutableListOf<Pair<String, String>>()
                    while (c.next().value) out += c.getString(0)!! to c.getString(1)!!
                    QueryResult.Value(out)
                }, 0).value
                extra.forEach { (type, name) -> run("DROP ${if (type == "view") "VIEW" else "TRIGGER"} IF EXISTS \"${name.replace("\"", "\"\"")}\"") }
                // Debe tener las tablas de la app.
                d.executeQuery(null, "SELECT count(*) FROM product", { c -> c.next(); QueryResult.Value(c.getLong(0)) }, 0)
                listOf("meta", "outbox", "appliedOp", "device", "changeLog").forEach { run("DELETE FROM $it") }
                rebuildChangeLog(d)
                run("INSERT INTO meta(key, content) VALUES ('epoch', '${Secure.token(9)}')")
            }
        } catch (e: Exception) {
            tmp.delete()
            log.warn("Negocio {}: archivo subido no válido: {}", businessId, e.message)
            throw IllegalArgumentException("El archivo no es una base de Vitrina POS válida")
        }
        swapIn(businessId, tmp)
        log.info("Negocio {}: datos subidos desde un equipo", businessId)
    }

    /** Anota cada fila como cambio, para que los equipos de la nube la reciban de nuevo. */
    private fun rebuildChangeLog(d: SqlDriver) {
        d.execute(null, "DELETE FROM changeLog", 0)
        com.vitrinapos.net.RowCodec.tables.values.forEach { t ->
            d.execute(null, "INSERT INTO changeLog(tbl, rowKey) SELECT '${t.name}', ${t.key} FROM ${t.name}", 0)
        }
    }

    /** Pone [file] como la base del negocio (cerrando la que estaba abierta). */
    private fun swapIn(businessId: Long, file: File) = synchronized(lockOf(businessId)) {
        closeOpen(businessId)
        val db = File(dir(businessId), "negocio.db")
        listOf("-wal", "-shm", "-journal").forEach { File(db.path + it).delete() }
        if (!file.renameTo(db)) { file.copyTo(db, overwrite = true); file.delete() }
    }

    /**
     * Restaura el negocio a [copy] (una copia ya revisada). Se conservan de la base actual: los comprobantes fiscales,
     * las secuencias y las facturas recibidas posteriores (lo que ya conoce la DGII no puede volver atrás),
     * y los datos propios de la nube (certificado, números usados). Los equipos vuelven a bajar todo (época nueva).
     * Devuelve cuántos comprobantes fiscales posteriores se conservaron.
     * Con [merge] = false (la base actual falta o está dañada) no se mezcla nada de ella: queda la copia tal cual.
     */
    fun restore(businessId: Long, copy: File, merge: Boolean = true): Int = synchronized(lockOf(businessId)) {
        // Se cierra la base abierta para que la actual quede completa en su archivo. Antes esto (y toda la mezcla) se hacía
        // con el candado general: una restauración larga detenía a todos los negocios. Ahora solo espera este negocio.
        closeOpen(businessId)
        val current = File(dir(businessId), "negocio.db")
        var kept = 0
        // Primero se pone el esquema de la copia al día; después, todo en una sola conexión (ATTACH vive en su conexión).
        JdbcSqliteDriver("jdbc:sqlite:${copy.path}", Properties(), VitrinaDb.Schema).use { }
        java.sql.DriverManager.getConnection("jdbc:sqlite:${copy.path}").use { c ->
            fun run(sql: String) = c.createStatement().use { it.execute(sql) }
            fun count(sql: String) = c.createStatement().use { st -> st.executeQuery(sql).use { r -> r.next(); r.getLong(1) } }
            fun cols(schema: String, table: String): List<String> = c.createStatement().use { st ->
                st.executeQuery("PRAGMA $schema.table_info($table)").use { r -> buildList { while (r.next()) add(r.getString("name")) } }
            }
            if (merge) run("ATTACH DATABASE '${current.path.replace("'", "''")}' AS cur")
            try {
                c.autoCommit = false
                if (merge) {
                    val before = count("SELECT count(*) FROM main.ecfDoc")
                    for (t in listOf("ecfDoc", "fiscalSequence", "ecfReceived", "ecfVoid")) {
                        val cs = cols("main", t).intersect(cols("cur", t).toSet()).joinToString(",")
                        if (cs.isNotEmpty()) run("INSERT OR IGNORE INTO main.$t($cs) SELECT $cs FROM cur.$t WHERE id NOT IN (SELECT id FROM main.$t)")
                    }
                    kept = (count("SELECT count(*) FROM main.ecfDoc") - before).toInt()
                    run("DELETE FROM main.meta")
                    run("INSERT INTO main.meta(key, content) SELECT key, content FROM cur.meta")
                } else log.warn("Negocio {}: se restaura sin mezclar la base de ahora (falta o está dañada)", businessId)
                run("INSERT OR REPLACE INTO main.meta(key, content) VALUES ('epoch', '${Secure.token(9)}')")
                // Los equipos vuelven a recibir cada fila.
                run("DELETE FROM main.changeLog")
                com.vitrinapos.net.RowCodec.tables.values.forEach { t ->
                    run("INSERT INTO main.changeLog(tbl, rowKey) SELECT '${t.name}', ${t.key} FROM main.${t.name}")
                }
                c.commit()
            } catch (e: Exception) {
                c.rollback(); throw e
            } finally {
                c.autoCommit = true
                if (merge) run("DETACH DATABASE cur")
            }
        }
        val tmp = File(dir(businessId), "restaurada.db")
        copy.copyTo(tmp, overwrite = true)
        val db = current
        listOf("-wal", "-shm", "-journal").forEach { File(db.path + it).delete() }
        if (!tmp.renameTo(db)) { tmp.copyTo(db, overwrite = true); tmp.delete() }
        kept
    }

    // ---------- Copias ----------

    /**
     * Copia en caliente de la base del negocio (2.7a): con una conexión aparte y sin el candado de escritura,
     * así no detiene las ventas (en WAL, leer no bloquea a quien escribe).
     */
    fun hotCopy(businessId: Long, dest: File) {
        val src = File(dir(businessId), "negocio.db")
        require(src.exists()) { "El negocio $businessId no tiene base" }
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        java.sql.DriverManager.getConnection("jdbc:sqlite:${src.path}").use { c ->
            c.createStatement().use { st -> st.execute("PRAGMA busy_timeout = 30000") }
            c.prepareStatement("VACUUM INTO ?").use { st -> st.setString(1, dest.path); st.execute() }
        }
    }

    /** Copia del momento para descargarla desde el panel. */
    fun backup(businessId: Long): File {
        val dest = File(File(root, "respaldos/descargas").apply { mkdirs() }, "negocio-$businessId-${System.currentTimeMillis()}.db")
        hotCopy(businessId, dest)
        return dest
    }

    /** Comprueba que una base esté sana (para revisar las copias). */
    fun integrityOk(file: File): Boolean = runCatching {
        JdbcSqliteDriver("jdbc:sqlite:${file.path}").use { d ->
            d.executeQuery(null, "PRAGMA integrity_check", { c -> c.next(); QueryResult.Value(c.getString(0)) }, 0).value == "ok"
        }
    }.getOrDefault(false)

    companion object {
        val ZONE: ZoneId = ZoneId.of("America/Santo_Domingo")

        /**
         * Cuántas bases dejar abiertas según la memoria del servidor: unas 10 por GB (mínimo 20, máximo 200).
         * Cada base abierta usa memoria fuera de Java (su caché) y en el mismo Droplet corre PostgreSQL.
         */
        fun maxOpenFor(totalRamBytes: Long): Int =
            if (totalRamBytes <= 0) 200 else Math.round(totalRamBytes / (1024.0 * 1024 * 1024) * 10).toInt().coerceIn(20, 200)

        /** La memoria total del equipo (0 si no se puede saber). */
        fun totalRam(): Long = runCatching {
            (java.lang.management.ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean).totalMemorySize
        }.getOrDefault(0L)
    }
}
