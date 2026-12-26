package com.vitrinapos.server

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Cómo le fue a un intento de enviar un correo: salió, probar más tarde (el servicio no contestó u ocupado) o no se repite. */
enum class MailResult { SENT, RETRY, FAILED }

/**
 * Envía correos. Con RESEND_API_KEY usa Resend; sin ella, solo los anota en el registro (para pruebas).
 * El servidor no llama a [send] dentro de un pedido: usa la fila de correos ([MailQueue], VitrinaServer.mail).
 */
interface Mailer {
    fun send(to: String, subject: String, text: String): Boolean
    /** Un solo intento, sin esperas (lo usa la fila de correos, que hace sus propios reintentos). Puede lanzar IOException. */
    fun deliver(to: String, subject: String, text: String): MailResult = if (send(to, subject, text)) MailResult.SENT else MailResult.RETRY
    /** Puede enviar correos de verdad (tiene la llave de Resend). */
    val configured: Boolean get() = false
}

/**
 * No envía nada: anota el correo en el registro (sin códigos) y guarda en memoria solo los últimos [keep] (las pruebas los leen).
 * Antes los guardaba todos: en un servidor sin la llave de Resend la lista crecía sin fin.
 */
class LogMailer(private val keep: Int = 50) : Mailer {
    private val log = LoggerFactory.getLogger("correo")
    private val last = ArrayDeque<Triple<String, String, String>>()
    /** Los últimos correos "enviados", del más viejo al más nuevo. */
    val sent: List<Triple<String, String, String>> get() = synchronized(last) { last.toList() }
    override fun send(to: String, subject: String, text: String): Boolean {
        synchronized(last) {
            last.addLast(Triple(to, subject, text))
            while (last.size > keep) last.removeFirst()
        }
        // Sin el código (recuperar contraseña, invitación): los registros del servidor no deben guardarlo.
        log.info("Correo (sin enviar) a {}: {}", to, subject.replace(Regex("[A-Za-z0-9]*\\d[A-Za-z0-9]{3,}"), "••••"))
        return true
    }
}

/**
 * Envía con Resend. Si falla por algo pasajero (la red, o Resend ocupado o caído: 429 o 5xx) lo intenta otra vez,
 * hasta 3 veces con una espera corta entre una y otra. Un error de nuestro lado (4xx: llave mala, correo inválido) no se repite.
 */
class ResendMailer(
    private val apiKey: String,
    private val from: String,
    /** Espera entre intentos (se cambia en las pruebas). */
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    /** Manda el cuerpo a Resend y devuelve el código y la respuesta (se cambia en las pruebas). */
    post: ((String) -> Pair<Int, String>)? = null,
) : Mailer {
    override val configured: Boolean get() = true
    private val log = LoggerFactory.getLogger("correo")
    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build() }
    private val post: (String) -> Pair<Int, String> = post ?: { body ->
        val req = HttpRequest.newBuilder(URI("https://api.resend.com/emails"))
            .timeout(Duration.ofSeconds(15))
            .header("Authorization", "Bearer $apiKey").header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build()
        http.sendWithin(req, HttpResponse.BodyHandlers.ofString()).let { it.statusCode() to it.body() }
    }

    private fun body(to: String, subject: String, text: String) = JsonObject(mapOf(
        "from" to JsonPrimitive(from), "to" to JsonArray(listOf(JsonPrimitive(to))),
        "subject" to JsonPrimitive(subject), "text" to JsonPrimitive(text),
    )).toString()

    /** Un intento: 2xx salió; 429 o 5xx, probar más tarde; otro 4xx (llave mala, correo inválido), no se repite. Lanza IOException sin red. */
    private fun once(body: String, attempt: Int, of: Int): MailResult {
        val (code, answer) = post(body)
        if (code in 200..299) return MailResult.SENT
        // La respuesta de Resend es su mensaje de error (no trae el contenido del correo).
        log.warn("Resend respondió {} (intento {} de {}): {}", code, attempt, of, answer.take(300))
        return if (code == 429 || code >= 500) MailResult.RETRY else MailResult.FAILED
    }

    override fun deliver(to: String, subject: String, text: String): MailResult = once(body(to, subject, text), 1, 1)

    override fun send(to: String, subject: String, text: String): Boolean {
        val body = body(to, subject, text)
        for (attempt in 1..ATTEMPTS) {
            val transient = try {
                when (once(body, attempt, ATTEMPTS)) { MailResult.SENT -> return true; MailResult.RETRY -> true; MailResult.FAILED -> false }
            } catch (e: IOException) {
                log.warn("No se pudo enviar el correo (intento {} de {}): {}", attempt, ATTEMPTS, e.toString())
                true
            } catch (e: Exception) {
                log.warn("No se pudo enviar el correo", e)
                false
            }
            if (!transient || attempt == ATTEMPTS) return false
            runCatching { pause(1_000L * attempt * attempt) }
        }
        return false
    }

    companion object { const val ATTEMPTS = 3 }
}

/** Tipo del aviso del panel cuando los correos no salen. */
const val MAIL_ALERT = "correo"

/**
 * Al arrancar: si los correos no salen (falta la llave de Resend), lo dice claro en el registro y deja un aviso abierto
 * en el panel → Vigilancia, porque sin correo los códigos (recuperar contraseña, invitaciones) no le llegan a nadie.
 * Cuando ya salen, el aviso se cierra.
 */
fun warnIfMailOff(control: ControlStore, mailer: Mailer) {
    if (!mailer.configured) LoggerFactory.getLogger("correo").warn("ATENCIÓN: falta RESEND_API_KEY. Los correos NO se envían: los códigos para " +
        "recuperar la contraseña, las invitaciones, los recibos y los avisos no le llegan a nadie. Ponla con el comando vitrina-correo.")
    val open = control.openAlerts().filter { it.kind == MAIL_ALERT }
    if (mailer.configured) { open.forEach { control.resolveAlert(it.id) }; return }
    if (open.isEmpty()) control.addAlert(MAIL_ALERT, "Los correos no se envían",
        "Falta la llave de Resend: los códigos para recuperar la contraseña, las invitaciones, los recibos y los avisos no le llegan a nadie. " +
            "Ponla en el servidor con el comando vitrina-correo.", false)
}
