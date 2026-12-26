package com.vitrinapos.server

import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.applicationEnvironment
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hilos donde se atienden los pedidos (incidente del 11/12).
 *
 * Antes, Ktor atendía cada pedido en los hilos de su motor de red (Netty): tantos como núcleos tiene el Droplet (1 o 2).
 * Casi todo lo que hace un pedido espera algo (PostgreSQL, el SQLite del negocio, un banco, Resend): con un solo pedido
 * trabado, el servidor entero dejaba de contestar (también /salud), y al apagarse Netty esperaba sin límite a ese hilo.
 * Ahora cada pedido corre aquí (hasta [max] a la vez; los demás esperan su turno en la cola). Un pedido que espera la
 * próxima venta (/v1/cambios) no ocupa ningún hilo mientras espera.
 */
class RequestPool(val max: Int = 96) : AutoCloseable {
    private val n = AtomicInteger()
    val executor = ThreadPoolExecutor(max, max, 30, TimeUnit.SECONDS, LinkedBlockingQueue()) { r ->
        Thread(r, "pedido-${n.incrementAndGet()}").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    val dispatcher: CoroutineDispatcher = executor.asCoroutineDispatcher()

    fun stats(): String = "Hilos de pedidos: ${executor.activeCount} trabajando de ${executor.poolSize} abiertos (máximo $max), ${executor.queue.size} pedidos en espera"

    /** ¿Hay un hilo libre que conteste a tiempo? (vigía interno). Lanza si no. */
    fun ping(timeoutMs: Long) { executor.submit { }.get(timeoutMs, TimeUnit.MILLISECONDS) }

    override fun close() { executor.shutdownNow() }
}

/**
 * El motor de red del servidor. Los hilos de Netty solo leen y escriben en la red; los pedidos corren en [RequestPool]
 * (ver vitrinaApi). Al apagar: 0,5 s de gracia y como mucho 2 s más para los pedidos en curso.
 */
fun vitrinaEngine(
    server: VitrinaServer, port: Int, host: String = "0.0.0.0",
    /** Rutas de más (solo las pruebas). */
    extra: io.ktor.server.application.Application.() -> Unit = {},
): EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration> =
    embeddedServer(Netty, applicationEnvironment(), configure = {
        connector { this.port = port; this.host = host }
        // Pocos hilos bastan (solo pasan el pedido a los hilos de pedidos), pero nunca uno solo.
        callGroupSize = maxOf(parallelism, 4)
        shutdownGracePeriod = 500
        shutdownTimeout = 2_000
        // Escribir la respuesta a un equipo con mala señal (una foto, una copia) tiene su tiempo; después se corta.
        responseWriteTimeoutSeconds = 30
    }) { vitrinaApi(server); extra() }

/**
 * Apagado con tiempo límite (incidente del 11/12: el servidor no se apagaba y systemd lo mató a los 90 s).
 * Cada paso corre en su propio hilo y se espera como mucho su tiempo; si no termina, se sigue con el siguiente.
 * Si el apagado entero pasa de [hardLimitMs], se escribe un volcado de hilos (para saber qué lo trabó) y se cierra el
 * proceso a la fuerza ([halt]).
 */
class Shutdown(
    private val hardLimitMs: Long = 22_000,
    private val dumpDir: File? = null,
    private val halt: (Int) -> Unit = { Runtime.getRuntime().halt(it) },
) {
    private val log = LoggerFactory.getLogger("vitrina")
    class Step(val name: String, val maxMs: Long, val run: () -> Unit)

    /** Corre los pasos en orden. Devuelve los que no terminaron a tiempo. */
    fun run(steps: List<Step>): List<String> {
        val started = System.currentTimeMillis()
        val done = java.util.concurrent.CountDownLatch(1)
        val guard = Thread({
            if (!done.await(hardLimitMs, TimeUnit.MILLISECONDS)) {
                val f = dumpDir?.let { ThreadDump.write(it, "El apagado no terminó en ${hardLimitMs / 1000} s", prefix = "apagado") }
                log.warn("El apagado no terminó en {} s: se cierra a la fuerza. Volcado de hilos en {}", hardLimitMs / 1000, f?.path ?: "(sin volcado)")
                halt(0)
            }
        }, "apagado-limite").apply { isDaemon = true; start() }
        val late = mutableListOf<String>()
        try {
            for (s in steps) {
                val t = Thread({ runCatching { s.run() }.onFailure { log.warn("Al apagar ({}): {}", s.name, it.toString()) } }, "apagado-${s.name}").apply { isDaemon = true; start() }
                t.join(s.maxMs)
                if (t.isAlive) { late += s.name; log.warn("Al apagar: «{}» no terminó en {} ms; se sigue sin esperarlo", s.name, s.maxMs) }
            }
        } finally {
            done.countDown()
        }
        log.info("Servidor apagado en {} ms", System.currentTimeMillis() - started)
        guard.interrupt()
        return late
    }
}

/**
 * Apaga el servidor (lo usa el apagado del proceso; las pruebas lo miden). Todo en menos de ~20 s: los equipos que esperan
 * cambios reciben su respuesta, se deja de recibir pedidos, se paran las tareas y el envío a la DGII (hasta 8 s para que su
 * respuesta quede guardada), los trabajos de fondo terminan lo que tienen en curso, los correos que no salieron se guardan
 * en la base central (salen al volver a arrancar) y se cierran las bases. Un paso que no termina a tiempo no detiene a los demás; si todo pasa de
 * 22 s, se escribe un volcado de hilos y se cierra a la fuerza. Devuelve los pasos que no terminaron a tiempo.
 */
fun shutdownServer(
    server: VitrinaServer, engine: EmbeddedServer<*, *>, jobs: DailyJobs?, autovigia: Autovigia?, dumpDir: File,
    halt: (Int) -> Unit = { Runtime.getRuntime().halt(it) },
): List<String> {
    server.stopping.value = true
    return Shutdown(dumpDir = dumpDir, halt = halt).run(listOf(
        Shutdown.Step("vigia-interno", 1_000) { autovigia?.close() },
        // Un instante para que salgan las respuestas de los que esperaban cambios; después Netty deja de recibir.
        Shutdown.Step("pedidos", 5_000) { Thread.sleep(200); engine.stop(500, 2_000) },
        Shutdown.Step("tareas", 9_000) {
            val t = Thread { runCatching { jobs?.stop(3) } }.apply { isDaemon = true; start() }
            runCatching { server.monitor.stop() }
            runCatching { server.dispatcher?.stop(8) }
            t.join(4_000)
        },
        // Antes de cerrar las bases: los recibos y avisos en curso terminan (hasta 1,5 s) y los correos de la fila se guardan.
        Shutdown.Step("fondo", 2_000) { server.background.stop(1_500) },
        Shutdown.Step("correo", 3_500) { server.mail.stop(2_000) },
        Shutdown.Step("bases", 4_000) { server.tenants.close() },
        Shutdown.Step("base-central", 2_000) { server.control.close() },
        Shutdown.Step("hilos", 500) { server.requests.close() },
    ))
}

/**
 * Envía con un tiempo límite total. El tiempo del pedido de Java ([HttpRequest.timeout]) solo cuenta hasta que llegan los
 * encabezados de la respuesta: un servidor que se queda callado a mitad del cuerpo podía dejar el hilo esperando para
 * siempre. Aquí el pedido entero (también el cuerpo) tiene como límite su tiempo más [extraMs]; si se pasa, se cancela.
 */
fun <T> HttpClient.sendWithin(request: HttpRequest, handler: HttpResponse.BodyHandler<T>, extraMs: Long = 5_000): HttpResponse<T> {
    val limit = request.timeout().map { it.toMillis() }.orElse(60_000L) + extraMs
    val f = sendAsync(request, handler)
    try {
        return f.get(limit, TimeUnit.MILLISECONDS)
    } catch (e: TimeoutException) {
        f.cancel(true)
        throw HttpTimeoutException("Sin respuesta completa de ${request.uri().host} en ${limit / 1000} s")
    } catch (e: InterruptedException) {
        f.cancel(true); Thread.currentThread().interrupt()
        throw IOException("Interrumpido esperando a ${request.uri().host}", e)
    } catch (e: ExecutionException) {
        throw (e.cause as? IOException) ?: (e.cause as? RuntimeException) ?: IOException(e.cause ?: e)
    }
}
