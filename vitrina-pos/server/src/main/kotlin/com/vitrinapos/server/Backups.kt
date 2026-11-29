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

@Serializable
data class BackupState(
    val lastRun: Long = 0,
    val lastRunMs: Long = 0,
    val running: Boolean = false,
    val cloudConfigured: Boolean = false,
    val central: BackupEntry? = null,
    val businesses: Map<String, BackupEntry> = emptyMap(),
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
 */
class Backups(
    dataDir: File,
    private val tenants: Tenants,
    private val databaseUrl: String,
    backupKey: ByteArray,
    private val spaces: Spaces?,
) {
    private val log = LoggerFactory.getLogger("copias")
    val root = File(dataDir, "respaldos").apply { mkdirs() }
    private val stateFile = File(root, "estado.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val encKey = hmac(backupKey, "vitrina-copias-cifrado")
    private val macKey = hmac(backupKey, "vitrina-copias-firma")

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
        var cloud = false
        var error = ""
        if (spaces != null) runCatching { upload(gz, "negocios/negocio-$id/$day.db.gz.enc"); pruneCloud("negocios/negocio-$id/", day) ; cloud = true }
            .onFailure { error = "No se pudo subir a Spaces: ${it.message}" }
        return BackupEntry(day.toString(), gz.length(), ok = true, cloud = cloud, error = error, at = System.currentTimeMillis())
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
        var cloud = false
        var error = ""
        if (spaces != null) runCatching { upload(out, "central/$day.dump.enc"); pruneCloud("central/", day); cloud = true }
            .onFailure { error = "No se pudo subir a Spaces: ${it.message}" }
        return BackupEntry(day.toString(), out.length(), ok = true, cloud = cloud, error = error, at = System.currentTimeMillis())
    }

    // ---------- Fuera del servidor ----------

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
            // Cómo estaba antes de restaurar, por si hay que volver atrás.
            val safety = File(dir, "antes-de-restaurar-${System.currentTimeMillis()}.db")
            tenants.hotCopy(id, safety)
            gzip(safety, File(safety.path + ".gz")); safety.delete()
            val kept = tenants.restore(id, db)
            log.warn("Negocio {} restaurado a la copia del {} ({} comprobantes fiscales posteriores conservados)", id, day, kept)
            return "Negocio restaurado a la copia del $day." + if (kept > 0) " Se conservaron $kept comprobantes fiscales emitidos después." else ""
        } finally { work.deleteRecursively() }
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
        val iv = Secure.bytes(16)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(macKey, "HmacSHA256")) }
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv)) }
        out.write(MAGIC); out.write(iv); mac.update(MAGIC); mac.update(iv)
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf); if (n < 0) break
            val c = cipher.update(buf, 0, n); if (c != null) { out.write(c); mac.update(c) }
        }
        cipher.doFinal()?.let { out.write(it); mac.update(it) }
        out.write(mac.doFinal())
    }

    /** Revisa la firma de todo el archivo antes de descifrar (si alguien lo cambió, no se usa). */
    fun decrypt(file: File, input: InputStream, out: OutputStream) {
        val total = file.length()
        require(total > MAGIC.size + 16 + 32) { "El archivo de la copia está incompleto" }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(macKey, "HmacSHA256")) }
        file.inputStream().use { i ->
            var left = total - 32
            val buf = ByteArray(1 shl 16)
            while (left > 0) { val n = i.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break; mac.update(buf, 0, n); left -= n }
            val tag = i.readNBytes(32)
            if (!MessageDigest.isEqual(tag, mac.doFinal())) throw IllegalStateException("La copia no se puede abrir: la llave BACKUP_KEY no es la misma o el archivo se dañó")
        }
        val head = input.readNBytes(MAGIC.size)
        require(head.contentEquals(MAGIC)) { "No es una copia de Vitrina POS" }
        val iv = input.readNBytes(16)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv)) }
        var left = total - MAGIC.size - 16 - 32
        val buf = ByteArray(1 shl 16)
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n < 0) break
            cipher.update(buf, 0, n)?.let(out::write); left -= n
        }
        cipher.doFinal()?.let(out::write)
    }

    companion object {
        private val MAGIC = "VPC1".toByteArray()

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
