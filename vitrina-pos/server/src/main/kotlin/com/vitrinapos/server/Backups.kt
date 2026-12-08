package com.vitrinapos.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.IsoFields
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Cómo quedó la copia de un negocio (o de la base central) la última vez. */
@Serializable
data class BackupEntry(
    val day: String = "",
    val size: Long = 0,
    /** La copia se revisó entera y está sana. */
    val ok: Boolean = false,
    /** Está también fuera del servidor (Spaces). */
    val cloud: Boolean = false,
    val error: String = "",
    val at: Long = 0,
)

/** Resultado de la prueba semanal de restaurar: se abre de verdad una copia de un negocio y de la base central. */
@Serializable
data class RestoreTest(
    val at: Long = 0,
    val ok: Boolean = false,
    /** Negocio probado esta vez (se van turnando). */
    val businessId: Long = 0,
    val day: String = "",
    val detail: String = "",
)

@Serializable
data class BackupState(
    val lastRun: Long = 0,
    val lastRunMs: Long = 0,
    val running: Boolean = false,
    val cloudConfigured: Boolean = false,
    val central: BackupEntry? = null,
    val businesses: Map<String, BackupEntry> = emptyMap(),
    val restoreTest: RestoreTest? = null,
)

/** Copias disponibles de un negocio: en el servidor y fuera de él. */
@Serializable
data class BackupList(val local: List<String>, val cloud: List<String>, val cloudError: String = "")

/**
 * Copias de seguridad (2.7a). Cada noche:
 * 1. copia en caliente de cada negocio (no detiene las ventas), revisada entera (integrity_check) y comprimida;
 * 2. copia de la base central (cuentas, planes, equipos) con pg_dump;
 * 3. todo cifrado (AES-256 + HMAC, con BACKUP_KEY) y subido a Spaces, comprobando que llegó completo;
 * 4. rotación: en el servidor, 7 días; fuera, 7 diarias + 4 semanales + 6 mensuales.
 * Si una noche no se pudo subir, la próxima sube lo que quedó pendiente. Una vez por semana se prueba restaurar una copia.
 * [oldKeys]: llaves con que se cifraron copias viejas (MASTER_KEY antes de existir BACKUP_KEY, o la de otro servidor):
 * solo sirven para abrirlas; lo nuevo se cifra siempre con [backupKey].
 */
class Backups(
    dataDir: File,
    private val tenants: Tenants,
    private val databaseUrl: String,
    backupKey: ByteArray,
    private val spaces: Spaces?,
    oldKeys: List<ByteArray> = emptyList(),
) {
    private val log = LoggerFactory.getLogger("copias")
    val root = File(dataDir, "respaldos").apply { mkdirs() }
    private val stateFile = File(root, "estado.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val keys: List<CopyKey> = (listOf(backupKey) + oldKeys).distinctBy { it.toList() }.map(::CopyKey)

    val cloudConfigured get() = spaces != null

    @Volatile private var running = false

    fun state(): BackupState = runCatching { json.decodeFromString(BackupState.serializer(), stateFile.readText()) }.getOrDefault(BackupState())
        .copy(running = running, cloudConfigured = spaces != null)

    private fun save(s: BackupState) = runCatching {
        val tmp = File(root, "estado.json.tmp"); tmp.writeText(json.encodeToString(BackupState.serializer(), s)); tmp.renameTo(stateFile)
    }

    // ---------- Copia de todos ----------

    /** Copia de todos los negocios y de la base central. Devuelve false si ya había una en curso. */
    fun runAll(ids: List<Long>, today: LocalDate = LocalDate.now(Tenants.ZONE)): Boolean {
        synchronized(this) { if (running) return false; running = true }
        val started = System.currentTimeMillis()
        try {
            var st = state()
            val central = runCatching { backupCentral(today) }.getOrElse { BackupEntry(today.toString(), error = it.message ?: "Error", at = System.currentTimeMillis()) }
            st = st.copy(central = central)
            save(st)
            val map = st.businesses.toMutableMap()
            for (id in ids) {
                if (!tenants.exists(id)) continue
                map[id.toString()] = runCatching { backupBusiness(id, today) }.getOrElse {
                    log.error("No se pudo copiar el negocio $id", it)
                    BackupEntry(today.toString(), error = it.message ?: "Error", at = System.currentTimeMillis())
                }
                save(st.copy(businesses = map))
            }
            save(st.copy(businesses = map, lastRun = started, lastRunMs = System.currentTimeMillis() - started))
            val bad = map.values.count { !it.ok || (spaces != null && !it.cloud) } + if (central.ok && (spaces == null || central.cloud)) 0 else 1
            log.info("Copias de la noche: {} negocios en {} s, {} con problemas", map.size, (System.currentTimeMillis() - started) / 1000, bad)
            // Una vez por semana se comprueba que una copia de verdad se puede abrir y restaurar.
            if (started - (st.restoreTest?.at ?: 0L) > TEST_EVERY_MS) runCatching { testRestore(ids) }.onFailure { log.error("Falló la prueba de restaurar", it) }
        } finally {
            running = false
        }
        return true
    }

    /** Copia de un negocio: en caliente, revisada, comprimida, cifrada y subida. */
    fun backupBusiness(id: Long, day: LocalDate): BackupEntry {
        val dir = File(root, "negocio-$id").apply { mkdirs() }
        val raw = File(dir, "$day.tmp.db")
        val gz = File(dir, "$day.db.gz")
        try {
            tenants.hotCopy(id, raw)
            if (!tenants.integrityOk(raw)) throw IllegalStateException("La copia no pasó la revisión de integridad")
            gzip(raw, gz)
        } finally { raw.delete() }
        pruneLocal(dir, day)
        val error = syncCloud(dir, ".db.gz", "negocios/negocio-$id/", day)
        return BackupEntry(day.toString(), gz.length(), ok = true, cloud = spaces != null && error.isEmpty(), error = error, at = System.currentTimeMillis())
    }

    /** Copia de la base central (PostgreSQL) con pg_dump, en su formato comprimido. */
    fun backupCentral(day: LocalDate): BackupEntry {
        val dir = File(root, "central").apply { mkdirs() }
        val out = File(dir, "$day.dump")
        val pg = PgUrl.parse(databaseUrl)
        val p = ProcessBuilder("pg_dump", "-h", pg.host, "-p", pg.port, "-U", pg.user, "-Fc", "-f", out.path, pg.db)
            .redirectErrorStream(true).apply { environment()["PGPASSWORD"] = pg.password }.start()
        val msg = p.inputStream.bufferedReader().readText()
        if (p.waitFor() != 0 || out.length() == 0L) { out.delete(); throw IllegalStateException("pg_dump falló: ${msg.take(200)}") }
        pruneLocal(dir, day)
        val error = syncCloud(dir, ".dump", "central/", day)
        return BackupEntry(day.toString(), out.length(), ok = true, cloud = spaces != null && error.isEmpty(), error = error, at = System.currentTimeMillis())
    }

    // ---------- Fuera del servidor ----------

    /**
     * Sube a Spaces las copias de [dir] que todavía no están allá (la de hoy primero y las que quedaron pendientes
     * de noches en que Spaces falló), y rota las de afuera. Devuelve "" si todo quedó arriba, o el motivo.
     */
    private fun syncCloud(dir: File, suffix: String, prefix: String, today: LocalDate): String {
        val s = spaces ?: return ""
        return runCatching {
            val remote = s.list(prefix).associate { it.key.substringAfterLast('/') to it.size }
            val local = dir.listFiles()?.filter { it.isFile && it.name.endsWith(suffix) && isDay(it.name.removeSuffix(suffix)) }
                ?.sortedByDescending { it.name }.orEmpty()
            for (f in local) {
                // Ya está arriba y completa (cifrada pesa lo mismo más la cabecera y la firma).
                if (remote[f.name + ".enc"] == f.length() + OVERHEAD) continue
                upload(f, prefix + f.name + ".enc")
                if (!f.name.startsWith(today.toString())) log.info("Se subió a Spaces una copia que había quedado pendiente: {}{}", prefix, f.name)
            }
            pruneCloud(prefix, today)
            ""
        }.getOrElse { "No se pudo subir a Spaces (se vuelve a intentar en la próxima copia): ${it.message}" }
    }

    /** Cifra, sube y comprueba que el archivo llegó completo. */
    private fun upload(file: File, key: String) {
        val s = spaces ?: return
        val enc = File(file.parentFile, file.name + ".enc")
        try {
            file.inputStream().use { i -> enc.outputStream().use { o -> encrypt(i, o) } }
            s.put(key, enc)
            val size = s.size(key)
            if (size != enc.length()) throw IllegalStateException("En Spaces quedó de $size bytes y debía ser de ${enc.length()}")
        } finally { enc.delete() }
    }

    /** Prueba de Spaces: sube un archivo pequeño, lo lee y lo borra. */
    fun testCloud(): String {
        val s = spaces ?: throw IllegalStateException("Las copias fuera del servidor no están configuradas (comando vitrina-copias)")
        val key = "prueba/prueba-${System.currentTimeMillis()}.txt"
        s.putText(key, "Vitrina POS")
        val back = s.getText(key)
        s.delete(key)
        if (back != "Vitrina POS") throw IllegalStateException("Spaces devolvió otro contenido")
        return "Spaces funciona: bucket ${s.bucket} (${s.region})"
    }

    /** Copias de un negocio (fechas) en el servidor y en Spaces. */
    fun list(id: Long): BackupList {
        val local = File(root, "negocio-$id").listFiles()?.filter { it.name.endsWith(".db.gz") }?.map { it.name.removeSuffix(".db.gz") }?.sortedDescending().orEmpty()
        var error = ""
        val cloud = spaces?.let { s ->
            runCatching { s.list("negocios/negocio-$id/").map { it.key.substringAfterLast('/').removeSuffix(".db.gz.enc") }.filter { isDay(it) }.sortedDescending() }
                .getOrElse { error = it.message ?: "Error"; emptyList() }
        }.orEmpty()
        return BackupList(local.filter { isDay(it) }, cloud, error)
    }

    // ---------- Restaurar ----------

    /**
     * Restaura un negocio a la copia de [day] (del servidor, o de Spaces si [fromCloud] o si no está aquí).
     * Antes guarda una copia de cómo estaba. Los comprobantes fiscales emitidos después de esa fecha se conservan.
     */
    fun restore(id: Long, day: String, fromCloud: Boolean): String {
        require(isDay(day)) { "Fecha no válida" }
        val dir = File(root, "negocio-$id").apply { mkdirs() }
        val work = File(dir, "restaurar-${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val localGz = File(dir, "$day.db.gz")
            val gz = if (!fromCloud && localGz.exists()) localGz else {
                val s = spaces ?: throw IllegalStateException("No hay copia de ese día en el servidor y Spaces no está configurado")
                val enc = File(work, "copia.enc")
                s.get("negocios/negocio-$id/$day.db.gz.enc", enc)
                File(work, "copia.db.gz").also { out -> enc.inputStream().use { i -> out.outputStream().use { o -> decrypt(enc, i, o) } } }
            }
            val db = File(work, "copia.db")
            GZIPInputStream(gz.inputStream()).use { i -> db.outputStream().use { o -> i.copyTo(o) } }
            if (!tenants.integrityOk(db)) throw IllegalStateException("Esa copia no pasó la revisión de integridad")
            // La base de ahora puede faltar o estar dañada (justo cuando más hace falta restaurar): eso no debe impedirlo.
            val current = File(tenants.dir(id), "negocio.db")
            val healthy = current.exists() && tenants.integrityOk(current)
            saveBeforeRestore(id, dir, current, healthy)
            val kept = tenants.restore(id, db, merge = healthy)
            log.warn("Negocio {} restaurado a la copia del {} ({} comprobantes fiscales posteriores conservados)", id, day, kept)
            return "Negocio restaurado a la copia del $day." + when {
                !healthy -> " La base que había estaba dañada o no existía, así que no se pudieron conservar los comprobantes fiscales " +
                    "emitidos después de la copia: revisa en el portal de la DGII si falta alguno."
                kept > 0 -> " Se conservaron $kept comprobantes fiscales emitidos después."
                else -> ""
            }
        } finally { work.deleteRecursively() }
    }

    /** Guarda cómo estaba el negocio antes de restaurar, por si hay que volver atrás. Nunca impide la restauración. */
    private fun saveBeforeRestore(id: Long, dir: File, current: File, healthy: Boolean) {
        if (!current.exists()) { log.warn("Negocio {}: no tenía base; se restaura sin copia de antes", id); return }
        val safety = File(dir, "antes-de-restaurar-${System.currentTimeMillis()}.db")
        try {
            if (healthy) runCatching { tenants.hotCopy(id, safety) }.onFailure {
                log.warn("Negocio {}: no se pudo copiar la base de antes en caliente ({}); se guarda el archivo tal cual", id, it.message)
                current.copyTo(safety, overwrite = true)
            } else {
                log.warn("Negocio {}: la base de ahora está dañada; se guarda el archivo tal cual y no se mezclan sus comprobantes", id)
                current.copyTo(safety, overwrite = true)
                File(current.path + "-wal").takeIf { it.exists() }?.let { gzip(it, File(safety.path + "-wal.gz")) }
            }
            gzip(safety, File(safety.path + ".gz"))
        } catch (e: Exception) {
            log.warn("Negocio {}: no se pudo guardar la copia de antes de restaurar: {}", id, e.message)
        } finally { safety.delete() }
    }

    // ---------- Prueba semanal de restaurar ----------

    /**
     * Prueba de verdad que las copias sirven: baja (o toma del servidor) la última copia de un negocio (cada semana otro)
     * y la de la base central, las descifra y las revisa (el negocio con integrity_check; la central con pg_restore --list),
     * todo en una carpeta temporal sin tocar nada en uso. El resultado queda en el estado y la Vigilancia avisa si falla.
     */
    fun testRestore(ids: List<Long>): RestoreTest {
        val work = File(root, "prueba-${System.currentTimeMillis()}").apply { mkdirs() }
        val problems = mutableListOf<String>()
        val notes = mutableListOf<String>()
        var tested = 0L
        var testedDay = ""
        try {
            val candidates = ids.distinct().sorted().filter { tenants.exists(it) }
            val prev = state().restoreTest?.businessId ?: 0L
            val id = candidates.firstOrNull { it > prev } ?: candidates.firstOrNull()
            if (id != null) {
                tested = id
                runCatching {
                    val (gz, day, where) = latestBusinessCopy(id, work) ?: throw IllegalStateException("no tiene ninguna copia")
                    testedDay = day
                    val db = File(work, "negocio.db")
                    GZIPInputStream(gz.inputStream()).use { i -> db.outputStream().use { o -> i.copyTo(o) } }
                    if (!tenants.integrityOk(db)) throw IllegalStateException("la copia del $day ($where) no pasó la revisión de integridad")
                    notes += "Negocio $id: la copia del $day ($where) se abrió y está sana"
                }.onFailure { problems += "Negocio $id: ${it.message}" }
            }
            runCatching {
                val (dump, day, where) = latestCentralCopy(work) ?: throw IllegalStateException("no hay ninguna copia")
                val head = dump.inputStream().use { it.readNBytes(5) }
                if (!head.contentEquals("PGDMP".toByteArray())) throw IllegalStateException("la copia del $day ($where) no es una copia de PostgreSQL")
                val check = runCatching { ProcessBuilder("pg_restore", "--list", dump.path).redirectErrorStream(true).start() }.getOrNull()
                if (check == null) notes += "Base central: pg_restore no está instalado; solo se revisó que la copia del $day se abre"
                else {
                    val msg = check.inputStream.bufferedReader().readText()
                    if (check.waitFor() != 0) throw IllegalStateException("la copia del $day ($where) está dañada: ${msg.take(200)}")
                    notes += "Base central: la copia del $day ($where) se abrió y está completa"
                }
            }.onFailure { problems += "Base central: ${it.message}" }
        } finally { work.deleteRecursively() }
        val result = RestoreTest(System.currentTimeMillis(), problems.isEmpty(), tested, testedDay, (problems + notes).joinToString("\n"))
        synchronized(this) { save(state().copy(restoreTest = result)) }
        if (result.ok) log.info("Prueba de restaurar: bien. {}", result.detail) else log.error("Prueba de restaurar: FALLÓ. {}", result.detail)
        return result
    }

    /** La última copia de un negocio, ya descifrada: la de Spaces si está configurado (es la que salva si se pierde el servidor). */
    private fun latestBusinessCopy(id: Long, work: File): Triple<File, String, String>? {
        val l = list(id)
        if (spaces != null && l.cloud.isNotEmpty()) {
            val day = l.cloud.first()
            val enc = File(work, "negocio.enc")
            spaces.get("negocios/negocio-$id/$day.db.gz.enc", enc)
            val gz = File(work, "negocio.db.gz")
            enc.inputStream().use { i -> gz.outputStream().use { o -> decrypt(enc, i, o) } }
            return Triple(gz, day, "de Spaces")
        }
        val day = l.local.firstOrNull() ?: return null
        return Triple(File(root, "negocio-$id/$day.db.gz"), day, "del servidor")
    }

    /** La última copia de la base central, ya descifrada (de Spaces si está configurado). */
    private fun latestCentralCopy(work: File): Triple<File, String, String>? {
        val s = spaces
        if (s != null) {
            // Si Spaces no responde se prueba la del servidor (lo de Spaces ya lo avisa la Vigilancia por separado).
            val day = runCatching { s.list("central/") }.getOrElse { emptyList() }
                .map { it.key.substringAfterLast('/').removeSuffix(".dump.enc") }.filter { isDay(it) }.maxOrNull()
            if (day != null) {
                val enc = File(work, "central.enc")
                s.get("central/$day.dump.enc", enc)
                val dump = File(work, "central.dump")
                enc.inputStream().use { i -> dump.outputStream().use { o -> decrypt(enc, i, o) } }
                return Triple(dump, day, "de Spaces")
            }
        }
        val f = File(root, "central").listFiles()?.filter { it.name.endsWith(".dump") && isDay(it.name.removeSuffix(".dump")) }
            ?.maxByOrNull { it.name } ?: return null
        return Triple(f, f.name.removeSuffix(".dump"), "del servidor")
    }

    // ---------- Rotación ----------

    /** En el servidor: los últimos 7 días (y las copias "antes de restaurar" de 30 días). */
    private fun pruneLocal(dir: File, today: LocalDate) {
        dir.listFiles()?.forEach { f ->
            val d = runCatching { LocalDate.parse(f.name.substringBefore('.')) }.getOrNull()
            if (d != null && d.isBefore(today.minusDays(6))) f.delete()
            if (f.name.startsWith("antes-de-restaurar-") && f.lastModified() < System.currentTimeMillis() - 30L * 86_400_000L) f.delete()
        }
    }

    /** Fuera del servidor: 7 diarias, la última de cada una de 4 semanas y la última de cada uno de 6 meses. */
    private fun pruneCloud(prefix: String, today: LocalDate) {
        val s = spaces ?: return
        val items = s.list(prefix).mapNotNull { item -> runCatching { LocalDate.parse(item.key.substringAfterLast('/').substringBefore('.')) to item.key }.getOrNull() }
        val keep = keepDays(items.map { it.first }, today)
        items.filter { it.first !in keep }.forEach { runCatching { s.delete(it.second) } }
    }

    // ---------- Cifrado (AES-256-CTR + HMAC-SHA256: se lee por partes, sirve para copias grandes) ----------

    fun encrypt(input: InputStream, out: OutputStream) {
        val k = keys.first()
        val iv = Secure.bytes(16)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k.mac, "HmacSHA256")) }
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k.enc, "AES"), IvParameterSpec(iv)) }
        out.write(MAGIC); out.write(iv); mac.update(MAGIC); mac.update(iv)
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            val c = cipher.update(buf, 0, n); if (c != null) { out.write(c); mac.update(c) }
        }
        cipher.doFinal()?.let { out.write(it); mac.update(it) }
        out.write(mac.doFinal())
    }

    /**
     * Revisa la firma de todo el archivo antes de descifrar (si alguien lo cambió, no se usa).
     * Prueba las llaves en orden: BACKUP_KEY y después las viejas (MASTER_KEY de antes de que existiera BACKUP_KEY).
     */
    fun decrypt(file: File, input: InputStream, out: OutputStream) = decryptWith(keys, file, input, out)

    /** Las dos llaves que salen de una llave de copias: una para cifrar y otra para firmar. */
    class CopyKey(key: ByteArray) {
        val enc: ByteArray = hmac(key, "vitrina-copias-cifrado")
        val mac: ByteArray = hmac(key, "vitrina-copias-firma")
    }

    companion object {
        private val MAGIC = "VPC1".toByteArray()
        /** Lo que una copia cifrada pesa de más: cabecera, IV y firma. */
        private val OVERHEAD = (MAGIC.size + 16 + 32).toLong()
        /** Cada cuánto se prueba restaurar: una vez por semana (medio día menos, para que no se salte una noche). */
        private const val TEST_EVERY_MS = 6L * 86_400_000L + 12L * 3_600_000L

        /**
         * Llaves viejas con que puede haber copias: MASTER_KEY (las instalaciones de antes de BACKUP_KEY cifraban con ella)
         * y, para abrir copias de otro servidor, BACKUP_KEYS_ANTERIORES (llaves en base64 separadas por comas).
         */
        fun oldKeys(env: (String) -> String?, masterKey: ByteArray?): List<ByteArray> =
            listOfNotNull(masterKey) + env("BACKUP_KEYS_ANTERIORES").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
                .mapNotNull { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull()?.takeIf { k -> k.size >= 32 } }

        /** Descifra con la primera llave cuya firma coincide con la del archivo. */
        fun decryptWith(keys: List<CopyKey>, file: File, input: InputStream, out: OutputStream) {
            val total = file.length()
            require(total > OVERHEAD) { "El archivo de la copia está incompleto" }
            val k = keys.firstOrNull { macMatches(it, file, total) }
                ?: throw IllegalStateException("La copia no se puede abrir: no es de estas llaves (BACKUP_KEY, MASTER_KEY) o el archivo se dañó")
            val head = input.readNBytes(MAGIC.size)
            require(head.contentEquals(MAGIC)) { "No es una copia de Vitrina POS" }
            val iv = input.readNBytes(16)
            val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(k.enc, "AES"), IvParameterSpec(iv)) }
            var left = total - OVERHEAD
            val buf = ByteArray(1 shl 16)
            while (left > 0) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break
                cipher.update(buf, 0, n)?.let(out::write); left -= n
            }
            cipher.doFinal()?.let(out::write)
        }

        private fun macMatches(k: CopyKey, file: File, total: Long): Boolean {
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k.mac, "HmacSHA256")) }
            file.inputStream().use { i ->
                var left = total - 32
                val buf = ByteArray(1 shl 16)
                while (left > 0) { val n = i.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break; mac.update(buf, 0, n); left -= n }
                return MessageDigest.isEqual(i.readNBytes(32), mac.doFinal())
            }
        }

        private fun hmac(key: ByteArray, label: String): ByteArray =
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(label.toByteArray()) }

        private fun isDay(s: String) = runCatching { LocalDate.parse(s) }.isSuccess

        fun gzip(src: File, dest: File) {
            val tmp = File(dest.path + ".tmp")
            src.inputStream().use { i -> GZIPOutputStream(tmp.outputStream(), 1 shl 16).use { o -> i.copyTo(o, 1 shl 16) } }
            if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
        }

        /** Qué fechas se guardan fuera: las de los últimos 7 días, la última de cada una de las últimas 4 semanas y de los últimos 6 meses. */
        fun keepDays(days: List<LocalDate>, today: LocalDate): Set<LocalDate> {
            val sorted = days.distinct().sortedDescending()
            val keep = sorted.filter { !it.isBefore(today.minusDays(6)) }.toMutableSet()
            sorted.groupBy { it.get(IsoFields.WEEK_BASED_YEAR) * 100 + it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
                .entries.sortedByDescending { it.key }.take(4).forEach { keep += it.value.max() }
            sorted.groupBy { it.year * 100 + it.monthValue }
                .entries.sortedByDescending { it.key }.take(6).forEach { keep += it.value.max() }
            return keep
        }
    }
}

/** Datos de conexión de DATABASE_URL (jdbc:postgresql://servidor:puerto/base?user=…&password=…). */
data class PgUrl(val host: String, val port: String, val db: String, val user: String, val password: String) {
    companion object {
        fun parse(url: String): PgUrl {
            val u = java.net.URI(url.removePrefix("jdbc:"))
            val q = (u.rawQuery ?: "").split('&').filter { '=' in it }.associate {
                it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            return PgUrl(u.host ?: "127.0.0.1", (if (u.port > 0) u.port else 5432).toString(), u.path.trim('/'), q["user"].orEmpty(), q["password"].orEmpty())
        }
    }
}
