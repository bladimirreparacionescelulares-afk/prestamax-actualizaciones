package com.vitrinapos.server

import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Almacenamiento fuera del servidor (DigitalOcean Spaces, compatible con S3) para las copias de seguridad (2.7a).
 * Solo lo necesario: subir, bajar, ver si existe, listar y borrar. Firma AWS Signature V4 sin librerías extra.
 */
class Spaces(
    private val key: String,
    private val secret: String,
    val bucket: String,
    val region: String,
    endpoint: String? = null,
) {
    private val host = endpoint?.removePrefix("https://")?.removePrefix("http://")?.trimEnd('/') ?: "$region.digitaloceanspaces.com"
    private val scheme = if (endpoint?.startsWith("http://") == true) "http" else "https"
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build()

    class SpacesException(message: String, val code: Int = 0) : Exception(message)

    data class Item(val key: String, val size: Long)

    fun put(objectKey: String, file: File) {
        val hash = sha256Hex(file)
        val r = send("PUT", objectKey, emptyMap(), hash, HttpRequest.BodyPublishers.ofFile(file.toPath()), Duration.ofMinutes(30))
        if (r.statusCode() !in 200..299) throw SpacesException("No se pudo subir $objectKey (HTTP ${r.statusCode()}): ${r.body().take(200)}", r.statusCode())
    }

    fun putText(objectKey: String, text: String) {
        val bytes = text.toByteArray()
        val r = send("PUT", objectKey, emptyMap(), sha256Hex(bytes), HttpRequest.BodyPublishers.ofByteArray(bytes))
        if (r.statusCode() !in 200..299) throw SpacesException("No se pudo subir $objectKey (HTTP ${r.statusCode()}): ${r.body().take(200)}", r.statusCode())
    }

    fun get(objectKey: String, dest: File) {
        val req = signed("GET", objectKey, emptyMap(), EMPTY_HASH, HttpRequest.BodyPublishers.noBody(), Duration.ofMinutes(30))
        val r = http.sendWithin(req, HttpResponse.BodyHandlers.ofFile(dest.toPath()))
        if (r.statusCode() !in 200..299) { val msg = dest.readText().take(200); dest.delete(); throw SpacesException("No se pudo bajar $objectKey (HTTP ${r.statusCode()}): $msg", r.statusCode()) }
    }

    fun getText(objectKey: String): String {
        val r = send("GET", objectKey, emptyMap(), EMPTY_HASH, HttpRequest.BodyPublishers.noBody())
        if (r.statusCode() !in 200..299) throw SpacesException("No se pudo leer $objectKey (HTTP ${r.statusCode()})", r.statusCode())
        return r.body()
    }

    /** Tamaño del archivo en la nube, o null si no está. */
    fun size(objectKey: String): Long? {
        val r = send("HEAD", objectKey, emptyMap(), EMPTY_HASH, HttpRequest.BodyPublishers.noBody())
        if (r.statusCode() == 404) return null
        if (r.statusCode() !in 200..299) throw SpacesException("No se pudo revisar $objectKey (HTTP ${r.statusCode()})", r.statusCode())
        return r.headers().firstValueAsLong("Content-Length").orElse(-1)
    }

    fun delete(objectKey: String) {
        val r = send("DELETE", objectKey, emptyMap(), EMPTY_HASH, HttpRequest.BodyPublishers.noBody())
        if (r.statusCode() !in 200..299 && r.statusCode() != 404) throw SpacesException("No se pudo borrar $objectKey (HTTP ${r.statusCode()})", r.statusCode())
    }

    /** Archivos que empiezan con [prefix] (todas las páginas). */
    fun list(prefix: String): List<Item> {
        val out = mutableListOf<Item>()
        var token: String? = null
        do {
            val q = buildMap {
                put("list-type", "2"); put("prefix", prefix)
                token?.let { put("continuation-token", it) }
            }
            val r = send("GET", "", q, EMPTY_HASH, HttpRequest.BodyPublishers.noBody())
            if (r.statusCode() !in 200..299) throw SpacesException("No se pudo listar las copias (HTTP ${r.statusCode()}): ${r.body().take(200)}", r.statusCode())
            val body = r.body()
            Regex("<Contents>(.*?)</Contents>", RegexOption.DOT_MATCHES_ALL).findAll(body).forEach { m ->
                val k = Regex("<Key>(.*?)</Key>").find(m.groupValues[1])?.groupValues?.get(1) ?: return@forEach
                val size = Regex("<Size>(\\d+)</Size>").find(m.groupValues[1])?.groupValues?.get(1)?.toLongOrNull() ?: 0
                out += Item(unescapeXml(k), size)
            }
            token = if (body.contains("<IsTruncated>true</IsTruncated>")) Regex("<NextContinuationToken>(.*?)</NextContinuationToken>").find(body)?.groupValues?.get(1)?.let(::unescapeXml) else null
        } while (token != null)
        return out
    }

    // ---------- Firma AWS Signature V4 ----------

    private fun send(method: String, objectKey: String, query: Map<String, String>, payloadHash: String, body: HttpRequest.BodyPublisher,
                     timeout: Duration = Duration.ofSeconds(60)): HttpResponse<String> =
        try {
            http.sendWithin(signed(method, objectKey, query, payloadHash, body, timeout), HttpResponse.BodyHandlers.ofString())
        } catch (e: java.io.IOException) {
            throw SpacesException("Sin conexión con Spaces: ${e.message ?: e.javaClass.simpleName}")
        }

    private fun signed(method: String, objectKey: String, query: Map<String, String>, payloadHash: String, body: HttpRequest.BodyPublisher,
                       timeout: Duration): HttpRequest {
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        val amzDate = now.format(DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'"))
        val day = now.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val path = "/$bucket" + (if (objectKey.isEmpty()) "/" else "/" + objectKey.split('/').joinToString("/") { enc(it) })
        val canonicalQuery = query.entries.sortedBy { it.key }.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        val (signedHeaders, signature) = signature(secret, region, amzDate, method, path, canonicalQuery, host, payloadHash)
        val scope = "$day/$region/s3/aws4_request"
        val auth = "AWS4-HMAC-SHA256 Credential=$key/$scope, SignedHeaders=$signedHeaders, Signature=$signature"
        val uri = URI("$scheme://$host$path" + if (canonicalQuery.isNotEmpty()) "?$canonicalQuery" else "")
        return HttpRequest.newBuilder(uri).timeout(timeout)
            .header("x-amz-content-sha256", payloadHash).header("x-amz-date", amzDate).header("Authorization", auth)
            .method(method, body).build()
    }

    companion object {
        /** Firma AWS Signature V4 de un pedido (separada para comprobarla con los ejemplos oficiales de AWS). */
        internal fun signature(secret: String, region: String, amzDate: String, method: String, path: String, canonicalQuery: String,
                               host: String, payloadHash: String): Pair<String, String> {
            val day = amzDate.substring(0, 8)
            val headers = sortedMapOf("host" to host, "x-amz-content-sha256" to payloadHash, "x-amz-date" to amzDate)
            val signedHeaders = headers.keys.joinToString(";")
            val canonical = listOf(method, path, canonicalQuery, headers.entries.joinToString("") { "${it.key}:${it.value}\n" }, signedHeaders, payloadHash).joinToString("\n")
            val scope = "$day/$region/s3/aws4_request"
            val toSign = listOf("AWS4-HMAC-SHA256", amzDate, scope, sha256Hex(canonical.toByteArray())).joinToString("\n")
            var k = hmac(("AWS4$secret").toByteArray(), day)
            k = hmac(k, region); k = hmac(k, "s3"); k = hmac(k, "aws4_request")
            return signedHeaders to hmac(k, toSign).joinToString("") { "%02x".format(it) }
        }

        private const val EMPTY_HASH = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

        /** Lo arma desde las variables de entorno; null si no están (las copias quedan solo en el servidor). */
        fun fromEnv(env: (String) -> String?): Spaces? {
            val key = env("SPACES_KEY") ?: return null
            val secret = env("SPACES_SECRET") ?: return null
            val bucket = env("SPACES_BUCKET") ?: return null
            val region = env("SPACES_REGION") ?: return null
            return Spaces(key, secret, bucket, region, env("SPACES_ENDPOINT"))
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("*", "%2A").replace("%7E", "~")
        private fun hmac(key: ByteArray, data: String): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); doFinal(data.toByteArray()) }
        fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        fun sha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { i -> val buf = ByteArray(1 shl 16); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
        private fun unescapeXml(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    }
}
