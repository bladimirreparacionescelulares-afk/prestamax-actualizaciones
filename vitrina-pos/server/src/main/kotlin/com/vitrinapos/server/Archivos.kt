package com.vitrinapos.server

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.http.content.LocalFileContent
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import java.io.File

/**
 * Archivos que sube la gente (fotos, logos, documentos de empleados, comprobantes, videos de la pantalla).
 *
 * Seguridad (fase 1): se mira qué es el archivo POR DENTRO (sus primeros bytes), no su nombre. Solo se aceptan fotos
 * (JPG, PNG, WebP, GIF), PDF y, en la pantalla, videos MP4; lo demás (una página .html, un .svg o un .js disfrazados de
 * foto) se rechaza al subirlo y nunca se entrega. Al entregarlo, el tipo lo pone el servidor según lo que el archivo
 * es, y va con reglas que no dejan correr nada: aunque alguien lograra guardar otra cosa, el navegador no la ejecuta.
 */
object Archivos {
    enum class Kind(val ext: Set<String>, val type: ContentType) {
        JPG(setOf("jpg", "jpeg"), ContentType.Image.JPEG),
        PNG(setOf("png"), ContentType.Image.PNG),
        WEBP(setOf("webp"), ContentType("image", "webp")),
        GIF(setOf("gif"), ContentType.Image.GIF),
        PDF(setOf("pdf"), ContentType.Application.Pdf),
        MP4(setOf("mp4"), ContentType.Video.MP4),
    }

    val IMAGES = setOf(Kind.JPG, Kind.PNG, Kind.WEBP, Kind.GIF)
    val IMAGES_AND_PDF = IMAGES + Kind.PDF
    val ANY = Kind.entries.toSet()

    /** Nombre de un archivo subido: letras, números, guion, guion bajo y punto, con una extensión de las permitidas. */
    private val NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,79}")

    /** Qué es el archivo según sus primeros bytes (null si no es nada de lo permitido). */
    fun kindOf(head: ByteArray): Kind? {
        fun at(i: Int, s: String) = head.size >= i + s.length && String(head, i, s.length, Charsets.ISO_8859_1) == s
        return when {
            head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte() -> Kind.JPG
            head.size >= 8 && head[0] == 0x89.toByte() && at(1, "PNG\r\n\u001a\n") -> Kind.PNG
            at(0, "RIFF") && at(8, "WEBP") -> Kind.WEBP
            at(0, "GIF87a") || at(0, "GIF89a") -> Kind.GIF
            at(0, "%PDF-") -> Kind.PDF
            at(4, "ftyp") -> Kind.MP4
            else -> null
        }
    }

    fun kindOf(f: File): Kind? = runCatching { f.inputStream().use { kindOf(it.readNBytes(16)) } }.getOrNull()

    fun extOf(name: String) = name.substringAfterLast('.', "").lowercase()

    /** El nombre es seguro y su extensión es de uno de los tipos permitidos. */
    fun nameOk(name: String, allowed: Set<Kind> = IMAGES_AND_PDF): Boolean =
        NAME.matches(name) && allowed.any { extOf(name) in it.ext }

    /**
     * Revisa un archivo antes de guardarlo: el nombre tiene que ser seguro y el contenido de un tipo permitido. Si no, se
     * rechaza. (El tipo con que se entrega sale del contenido, no del nombre: ver [respondStored].)
     */
    fun check(name: String, bytes: ByteArray, allowed: Set<Kind> = IMAGES_AND_PDF) {
        if (!nameOk(name, allowed)) throw ApiError(HttpStatusCode.BadRequest, "Nombre no válido")
        val k = kindOf(bytes.copyOf(minOf(bytes.size, 16)))
        if (k == null || k !in allowed) throw ApiError(HttpStatusCode.UnsupportedMediaType, "Ese archivo no es una foto ni un PDF")
    }

    /** Reglas para entregar un archivo subido: nada se ejecuta ni se abre como página. */
    const val CSP = "default-src 'none'; img-src 'self'; media-src 'self'; style-src 'unsafe-inline'; sandbox"
}

/**
 * Entrega un archivo subido con el tipo que le corresponde por lo que es (no por su nombre) y con reglas que impiden
 * ejecutarlo. Si el archivo no es de un tipo permitido, no se entrega (aunque ya estuviera guardado de antes).
 */
suspend fun ApplicationCall.respondStored(f: File, allowed: Set<Archivos.Kind> = Archivos.IMAGES_AND_PDF) {
    val k = Archivos.kindOf(f)
    if (k == null || k !in allowed) throw ApiError(HttpStatusCode.NotFound, "No existe el archivo")
    with(response.headers) {
        if (!contains("X-Content-Type-Options")) append("X-Content-Type-Options", "nosniff")
        append("Content-Security-Policy", Archivos.CSP)
        // Un PDF se descarga: no se abre dentro del dominio.
        if (k == Archivos.Kind.PDF) append("Content-Disposition", "attachment; filename=\"documento.pdf\"")
    }
    respond(LocalFileContent(f, k.type))
}

/** Lee a lo más [max] bytes (si hay más, se corta ahí: quien llama ve que pasó del tope por el tamaño). */
fun java.io.InputStream.readLimited(max: Int): ByteArray = readNBytes(max)

/** Copia a lo más [max] bytes (el resto no se lee: quien llama ve que pasó del tope por el tamaño del archivo). */
fun java.io.InputStream.copyLimited(out: java.io.OutputStream, max: Long): Long {
    val buf = ByteArray(1 shl 16)
    var n = 0L
    while (n < max) {
        val r = read(buf, 0, minOf(buf.size.toLong(), max - n).toInt())
        if (r < 0) break
        out.write(buf, 0, r); n += r
    }
    return n
}
