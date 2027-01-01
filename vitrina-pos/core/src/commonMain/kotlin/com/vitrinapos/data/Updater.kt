package com.vitrinapos.data

import com.vitrinapos.AppInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Una versión publicada en GitHub (Releases), con el archivo para este sistema. */
data class AppUpdate(
    val version: String,
    val notes: String,
    /** Marcada como importante: el aviso sale en cada inicio aunque lo hayan cerrado. */
    val important: Boolean,
    val fileName: String,
    val url: String,
    val size: Long,
    /** SHA-256 que publica GitHub para el archivo (vacío si no lo trae). */
    val sha256: String,
    /** La firma de Vitrina POS del archivo (el archivo "<nombre>.firma" de la misma entrega); vacío si no la trae. */
    val signatureUrl: String = "",
)

/**
 * Busca versiones nuevas en las entregas ("Releases") del repositorio. Las de Vitrina llevan la etiqueta
 * vitrina-v1.2.3; el archivo se elige por su extensión (.apk en Android, .msi en Windows, .dmg en Mac).
 */
object Updater {
    const val REPO = "bladimirreparacionescelulares-afk/prestamax-actualizaciones"
    const val TAG_PREFIX = "vitrina-v"
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * La descarga de la página de Vitrina POS para este sistema ([extension]: la de [AppUpdate], "apk", "msi" o los .dmg
     * de Mac). Siempre se baja de ahí, nunca de un instalador guardado: así es la versión más nueva.
     */
    fun downloadPage(extension: String, base: String = com.vitrinapos.net.Cloud.DEFAULT_URL): String {
        val e = extension.lowercase()
        val kind = when {
            e == "msi" -> "windows"
            e == "apk" -> "android"
            "mac-apple" in e -> "mac-apple"
            "mac-intel" in e -> "mac-intel"
            else -> null
        }
        return base.trimEnd('/') + (kind?.let { "/sitio/descargar/$it" } ?: "/sitio#descargar")
    }

    /** Compara versiones "1.10.2" > "1.9.0" (por partes numéricas). */
    fun isNewer(candidate: String, current: String = AppInfo.VERSION): Boolean {
        val a = candidate.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val b = current.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Elige la versión más nueva que tenga archivo para este sistema ([extension]: "apk", "msi" o "dmg"). */
    fun pick(releasesJson: String, extension: String, current: String = AppInfo.VERSION): AppUpdate? {
        val list = runCatching { json.parseToJsonElement(releasesJson).jsonArray }.getOrNull() ?: return null
        return list.mapNotNull { el ->
            val r = el as? JsonObject ?: return@mapNotNull null
            if (r["draft"]?.jsonPrimitive?.booleanOrNull == true || r["prerelease"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
            val tag = r["tag_name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            if (!tag.startsWith(TAG_PREFIX)) return@mapNotNull null
            val version = tag.removePrefix(TAG_PREFIX)
            val asset = (r["assets"] as? JsonArray)?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(if (extension.startsWith("-")) extension else ".$extension", ignoreCase = true) == true } ?: return@mapNotNull null
            val body = r["body"]?.jsonPrimitive?.content.orEmpty()
            val name = asset["name"]!!.jsonPrimitive.content
            val signature = (r["assets"] as? JsonArray)?.map { it.jsonObject }
                ?.firstOrNull { it["name"]?.jsonPrimitive?.content == "$name$SIGNATURE_SUFFIX" }
                ?.get("browser_download_url")?.jsonPrimitive?.content.orEmpty()
            AppUpdate(
                version = version,
                notes = body.replace("[importante]", "", ignoreCase = true).trim(),
                important = body.contains("[importante]", ignoreCase = true),
                fileName = name,
                url = asset["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null,
                size = asset["size"]?.jsonPrimitive?.longOrNull ?: 0,
                sha256 = asset["digest"]?.jsonPrimitive?.content?.removePrefix("sha256:")?.lowercase().orEmpty(),
                signatureUrl = signature,
            )
        }.filter { isNewer(it.version, current) }.maxWithOrNull { x, y -> if (isNewer(x.version, y.version)) 1 else if (x.version == y.version) 0 else -1 }
    }

    /** Consulta GitHub. Devuelve null si no hay nada nuevo; lanza IOException si no hay conexión. */
    fun check(extension: String): AppUpdate? {
        val c = URL("https://api.github.com/repos/$REPO/releases?per_page=30").openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "VitrinaPOS/${AppInfo.VERSION}")
        try {
            if (c.responseCode != 200) throw IOException("GitHub respondió ${c.responseCode}")
            return pick(c.inputStream.bufferedReader().readText(), extension)
        } finally { c.disconnect() }
    }

    // ---------- Firma propia de Vitrina POS (S6) ----------

    /** Nombre del archivo de la firma en la entrega: el del instalador más esto. */
    const val SIGNATURE_SUFFIX = ".firma"
    const val UNSIGNED = "Esta actualización no trae la firma de Vitrina POS. Por seguridad no se instala: bájala desde la página de Vitrina POS."
    const val BAD_SIGNATURE = "La firma de esta actualización no es la de Vitrina POS. Por seguridad no se instala: bájala desde la página de Vitrina POS."

    /**
     * Lo que se firma: el nombre del instalador, su versión y su huella. Así una firma buena no sirve para otro archivo,
     * ni para hacer pasar un instalador viejo por una versión nueva.
     */
    fun signedText(fileName: String, version: String, sha256: String) = "vitrina-pos|$fileName|$version|${sha256.lowercase()}"

    /** La firma (ECDSA P-256 con SHA-256, como la hace openssl) es de alguna de las llaves públicas [keys] (X.509 en base64). */
    fun signatureOk(fileName: String, version: String, sha256: String, signature: ByteArray, keys: List<String>): Boolean {
        val text = signedText(fileName, version, sha256).toByteArray()
        return keys.any { k ->
            runCatching {
                val pub = java.security.KeyFactory.getInstance("EC")
                    .generatePublic(java.security.spec.X509EncodedKeySpec(java.util.Base64.getDecoder().decode(k.trim())))
                java.security.Signature.getInstance("SHA256withECDSA").run { initVerify(pub); update(text); verify(signature) }
            }.getOrDefault(false)
        }
    }

    /** Baja la firma (un archivo chico). */
    private fun fetchSignature(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "VitrinaPOS/${AppInfo.VERSION}")
        try {
            if (c.responseCode != 200) throw IOException("La firma respondió ${c.responseCode}")
            val bytes = c.inputStream.use { it.readNBytes(4096) }
            if (bytes.isEmpty()) throw IOException("La firma llegó vacía")
            return bytes
        } finally { c.disconnect() }
    }

    /** Partes que se bajan a la vez (con "Range": GitHub lo acepta). */
    const val PARTS = 4
    /** Un archivo más chico que esto se baja en una sola parte (igual puede seguir donde se quedó). */
    private const val MIN_SPLIT = 1L shl 20

    /** El servidor no aceptó bajar por partes (respondió el archivo entero). */
    private class NoRangeException : IOException("El servidor no acepta bajar por partes")

    /**
     * Descarga el instalador y comprueba que llegó completo y sin alterar. Se baja a archivos aparte y solo toma su nombre
     * final al terminar bien: nunca queda un instalador vacío o cortado listo para abrirse.
     *
     * Para que baje más rápido se pide en [parts] partes a la vez (cada una por su conexión). Si el servidor no acepta
     * partes, se baja entero por una sola conexión, como antes; si una parte falla, lo que falta se sigue bajando por una
     * sola conexión. Si se corta, lo ya bajado se queda guardado (archivos .partN) y el próximo intento sigue desde ahí.
     */
    fun download(u: AppUpdate, dir: File, parts: Int = PARTS, keys: List<String> = UpdateKeys.KEYS, progress: (Float) -> Unit): File {
        dir.mkdirs()
        val dest = File(dir, File(u.fileName).name)
        val info = File(dir, dest.name + ".info")
        // Sin el tamaño no se puede partir ni seguir: se baja entero, como antes.
        val ranges = if (u.size > 0) splitRanges(u.size, if (u.size >= MIN_SPLIT) parts.coerceAtLeast(1) else 1) else emptyList()
        val pieces = ranges.indices.map { File(dir, "${dest.name}.part$it") }
        // Lo bajado antes solo sirve si es de este mismo archivo (mismo nombre, tamaño y huella; sin huella, misma dirección).
        val key = listOf(dest.name, u.size, u.sha256.ifBlank { u.url }, ranges.size).joinToString("\n")
        val resume = ranges.isNotEmpty() && info.isFile && runCatching { info.readText() }.getOrNull() == key
        dir.listFiles()?.forEach { if (!resume || (it != info && it !in pieces)) it.delete() } // descargas viejas
        if (ranges.isEmpty()) return downloadWhole(u, dest, keys, progress)
        info.writeText(key)

        val lock = Any()
        val done = java.util.concurrent.atomic.AtomicLong()
        val report = { synchronized(lock) { progress((done.get().toFloat() / u.size).coerceIn(0f, 1f)) } }
        pieces.forEachIndexed { i, f -> if (f.length() > ranges[i].size()) f.delete() } // no cuadra: esa parte de nuevo
        done.set(pieces.sumOf { it.length() })
        if (done.get() > 0) report()
        val pending = { ranges.indices.filter { pieces[it].length() < ranges[it].size() } }
        try {
            // Todas las partes que faltan a la vez.
            val errors = java.util.Collections.synchronizedList(mutableListOf<Exception>())
            pending().map { i ->
                Thread {
                    try { downloadRange(u.url, u.size, ranges[i], pieces[i], done, report) } catch (e: Exception) { errors.add(e) }
                }.apply { isDaemon = true; start() }
            }.forEach { it.join() }
            if (errors.any { it is NoRangeException }) {
                // Este servidor no da partes: entero por una sola conexión.
                pieces.forEach { it.delete() }; info.delete()
                return downloadWhole(u, dest, keys, progress)
            }
            // Si alguna falló, lo que falta va por una sola conexión (una parte detrás de otra).
            for (i in pending()) downloadRange(u.url, u.size, ranges[i], pieces[i], done, report)
        } catch (e: NoRangeException) {
            pieces.forEach { it.delete() }; info.delete()
            return downloadWhole(u, dest, keys, progress)
        }
        // Se juntan las partes en orden y se comprueba la huella del archivo entero.
        val part = File(dir, dest.name + ".part")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            part.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                for (f in pieces) f.inputStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); md.update(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) { part.delete(); throw e }
        pieces.forEach { it.delete() }; info.delete()
        if (part.length() != u.size) { part.delete(); throw IOException("La descarga quedó incompleta") }
        return finish(u, md, part, dest, keys)
    }

    /** Cuántos bytes tiene el tramo (sin recorrerlo). */
    private fun LongRange.size() = last - first + 1

    /** Parte [size] bytes en [n] tramos seguidos (desde, hasta), sin tramos vacíos. */
    fun splitRanges(size: Long, n: Int): List<LongRange> {
        val count = n.toLong().coerceIn(1, size.coerceAtLeast(1))
        val chunk = size / count
        return (0 until count).map { i -> (i * chunk) until (if (i == count - 1) size else (i + 1) * chunk) }
    }

    /**
     * Baja el tramo [range] al archivo [piece], siguiendo desde lo que ya tenga. Lanza [NoRangeException] si el servidor
     * responde el archivo entero en vez del tramo.
     */
    private fun downloadRange(url: String, size: Long, range: LongRange, piece: File, done: java.util.concurrent.atomic.AtomicLong, report: () -> Unit) {
        val from = range.first + piece.length()
        if (from > range.last) return
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "VitrinaPOS/${AppInfo.VERSION}")
        c.setRequestProperty("Range", "bytes=$from-${range.last}")
        // Se pide sin comprimir: así los bytes son los del archivo (y cuadran con el tramo).
        c.setRequestProperty("Accept-Encoding", "identity")
        try {
            val code = c.responseCode
            // 200: mandó el archivo entero. 416: no le cuadra el tramo (el archivo no es del tamaño anunciado).
            if (code == 200 || code == 416) throw NoRangeException()
            if (code != 206) throw IOException("La descarga respondió $code")
            // "bytes 100-199/1000": tiene que ser justo el tramo pedido, de un archivo del tamaño anunciado.
            val cr = Regex("""bytes\s+(\d+)-\d+/(\d+|\*)""").find(c.getHeaderField("Content-Range").orEmpty())
            val total = cr?.groupValues?.get(2)?.toLongOrNull()
            if (cr?.groupValues?.get(1)?.toLongOrNull() != from || (total != null && total != size)) throw NoRangeException()
            val want = range.last - from + 1
            var got = 0L
            c.inputStream.use { input ->
                java.io.FileOutputStream(piece, true).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (got < want) {
                        val n = input.read(buf, 0, minOf(buf.size.toLong(), want - got).toInt())
                        if (n < 0) break
                        out.write(buf, 0, n); got += n
                        done.addAndGet(n.toLong()); report()
                    }
                }
            }
            if (got < want) throw IOException("La descarga quedó incompleta")
        } finally { c.disconnect() }
    }

    /** Baja el archivo entero por una sola conexión (cuando no se puede por partes). */
    private fun downloadWhole(u: AppUpdate, dest: File, keys: List<String>, progress: (Float) -> Unit): File {
        val part = File(dest.parentFile, dest.name + ".part")
        val c = URL(u.url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "VitrinaPOS/${AppInfo.VERSION}")
        val md = MessageDigest.getInstance("SHA-256")
        try {
            if (c.responseCode != 200) throw IOException("La descarga respondió ${c.responseCode}")
            val announced = c.contentLengthLong
            val total = announced.takeIf { it > 0 } ?: u.size
            var done = 0L
            c.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); md.update(buf, 0, n); done += n
                        if (total > 0) progress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (done == 0L) throw IOException("La descarga llegó vacía. Inténtalo otra vez.")
            if ((u.size > 0 && done != u.size) || (announced > 0 && done != announced)) throw IOException("La descarga quedó incompleta")
        } catch (e: Exception) {
            part.delete(); throw e
        } finally { c.disconnect() }
        return finish(u, md, part, dest, keys)
    }

    /**
     * Comprueba la huella publicada y, si la app trae llaves de Vitrina POS ([keys]), la firma: sin firma buena no se
     * instala (aunque alguien haya cambiado el instalador en GitHub, no tiene la llave secreta). Después le pone al
     * instalador su nombre final.
     */
    private fun finish(u: AppUpdate, md: MessageDigest, part: File, dest: File, keys: List<String>): File {
        val hash = md.digest().joinToString("") { "%02x".format(it) }
        if (u.sha256.isNotBlank() && hash != u.sha256) { part.delete(); throw IOException("El archivo descargado no coincide con el publicado. Inténtalo otra vez.") }
        if (keys.isNotEmpty()) {
            if (u.signatureUrl.isBlank()) { part.delete(); throw IOException(UNSIGNED) }
            val sig = try { fetchSignature(u.signatureUrl) } catch (e: IOException) { part.delete(); throw IOException("No se pudo bajar la firma de la actualización. Inténtalo otra vez.", e) }
            if (!signatureOk(u.fileName, u.version, hash, sig, keys)) { part.delete(); throw IOException(BAD_SIGNATURE) }
        }
        if (!moveIntoPlace(part, dest)) { part.delete(); throw IOException("No se pudo guardar el instalador descargado") }
        return dest
    }

    /**
     * Le pone su nombre final al instalador. En Windows el antivirus (Defender) suele revisar el archivo recién bajado y
     * lo tiene trancado unos segundos: un solo intento de renombrar falla. Se reintenta hasta ~15 s y, si sigue trancado,
     * se copia (el antivirus deja leer mientras revisa).
     */
    fun moveIntoPlace(part: File, dest: File, tries: Int = 30, waitMs: Long = 500): Boolean {
        repeat(tries) { i ->
            try {
                java.nio.file.Files.move(part.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                return true
            } catch (_: Exception) {
                if (i < tries - 1) Thread.sleep(waitMs)
            }
        }
        return try {
            java.nio.file.Files.copy(part.toPath(), dest.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            part.delete()
            dest.length() > 0
        } catch (_: Exception) { false }
    }
}
