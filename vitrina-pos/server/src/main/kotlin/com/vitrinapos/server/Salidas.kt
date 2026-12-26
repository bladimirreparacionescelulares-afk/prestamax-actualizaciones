package com.vitrinapos.server

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

// ================= Llamadas a servicios de afuera (incidente del 11/12) =================
// Los bancos (Azul, CardNET, PayPal), el correo (Resend), WhatsApp (Meta) y la DGII a veces tardan o no contestan. Antes, un
// banco lento podía dejar ocupados muchos de los 96 hilos de los pedidos y trabar a todos los negocios. Ahora:
//  - Lo que el cliente no tiene que ver al momento (correos, recibos por WhatsApp, borrar una tarjeta en el banco) sale en
//    una fila aparte, nunca dentro del pedido.
//  - Lo que sí tiene que ver al momento (abrir la página del banco, cobrar con la tarjeta guardada) sigue en el pedido, pero
//    con un tiempo límite corto, un máximo de llamadas a la vez por servicio ([Guard.max]: el compartimiento) y un corte
//    cuando no contesta (el disyuntor): después de [Guard.failuresToOpen] fallas seguidas, durante un minuto se contesta
//    enseguida "El banco no está contestando ahora; intenta en un minuto" sin llamarlo; después se deja pasar una llamada de
//    prueba y, si contesta, todo vuelve a la normalidad.
//  - Nunca se llama a un servicio de afuera dentro de una transacción de la base central ni con el candado de escritura de
//    la base de un negocio ([Salidas.forbidden]).

/** Un servicio de afuera no está contestando (corte abierto) o ya tiene demasiadas llamadas esperando. No se llamó. */
class ServiceDown(val service: String, message: String) : ApiError(HttpStatusCode.ServiceUnavailable, message)

/** Se intentó llamar a un servicio de afuera dentro de una transacción o con el candado de un negocio (un error del programa). */
class OutboundInTransaction(message: String) : IllegalStateException(message)

/** Una fila de cosas por salir (para Vigilancia). [waiting]: en memoria; [saved]: guardadas en la base para después. */
@Serializable
data class QueueInfo(val name: String, val label: String, val waiting: Int, val saved: Int = 0, val oldestMs: Long = 0, val failed: Long = 0)

/** Cómo está un servicio de afuera (para Vigilancia). Nada secreto: el nombre, el estado y cuántas llamadas hay. */
@Serializable
data class ServiceInfo(
    val name: String, val label: String,
    /** cerrado (contesta), abierto (cortado por un minuto) o probando (se dejó pasar una llamada de prueba). */
    val state: String,
    val inFlight: Int, val max: Int, val failures: Int, val openedAt: Long = 0, val rejected: Long = 0,
)

/**
 * Un servicio de afuera con su compartimiento (como mucho [max] llamadas a la vez; quien no consigue turno en [waitMs] recibe
 * [downMessage] sin esperar más) y su disyuntor.
 */
class Guard internal constructor(
    val key: String,
    val label: String,
    val max: Int,
    private val downMessage: String,
    private val owner: Salidas,
    /** ¿Este error quiere decir que el servicio no contesta? (un "no" del servicio no cuenta: sí contestó). */
    private val isDown: (Throwable) -> Boolean,
    val failuresToOpen: Int = 5,
    /** Las fallas cuentan seguidas si no pasa más que esto entre una y otra. */
    private val windowMs: Long = 120_000,
    /** Cuánto se corta. */
    val openMs: Long = 60_000,
    /** Cuánto se espera un turno libre. */
    private val waitMs: Long = 2_000,
) {
    private val log = LoggerFactory.getLogger("salidas")
    private val slots = Semaphore(max, true)
    private val busy = AtomicInteger()
    private val rejectedCount = AtomicLong()
    private var failures = 0
    private var lastFailure = 0L
    private var openUntil = 0L
    private var trial = false
    /** La última vez que se cortó (0 = nunca). */
    @Volatile var openedAt = 0L
        private set

    /**
     * Llama al servicio. [failed]: si la respuesta cuenta como "no contesta" (por ejemplo un 503). Lanza [ServiceDown] sin
     * llamar si está cortado o no hay turno; lanza IllegalStateException si se intenta dentro de una transacción.
     */
    fun <T> call(failed: (T) -> Boolean = { false }, block: () -> T): T {
        owner.forbidden()?.let { why ->
            val e = OutboundInTransaction("No se puede llamar a $label $why")
            log.error("Llamada a un servicio de afuera en mal lugar (no se hizo)", e)
            throw e
        }
        val isTrial = admit()
        val got = try { slots.tryAcquire(waitMs, TimeUnit.MILLISECONDS) } catch (e: InterruptedException) {
            if (isTrial) endTrial(); Thread.currentThread().interrupt(); throw IOException("Interrumpido esperando turno para $label", e)
        }
        if (!got) {
            if (isTrial) endTrial()
            rejectedCount.incrementAndGet()
            log.warn("{}: ya hay {} llamadas esperando respuesta; esta no se hizo", label, max)
            throw ServiceDown(key, downMessage)
        }
        busy.incrementAndGet()
        try {
            val r = try { block() } catch (e: Throwable) {
                if (e !is ServiceDown && isDown(e)) failure(e.toString()) else success()
                throw e
            }
            if (failed(r)) failure("respuesta de error") else success()
            return r
        } finally {
            busy.decrementAndGet()
            slots.release()
        }
    }

    /** ¿Está cortado ahora? (antes de apartar un cobro, para no apartarlo en balde). */
    fun isOpen(): Boolean = synchronized(this) { openUntil != 0L && owner.clock() < openUntil }

    /** Si está cortado, lanza [ServiceDown] (sin llamar a nadie). */
    fun ensureUp() { if (isOpen()) { rejectedCount.incrementAndGet(); throw ServiceDown(key, downMessage) } }

    private fun admit(): Boolean = synchronized(this) {
        if (openUntil == 0L) return false
        if (owner.clock() < openUntil || trial) { rejectedCount.incrementAndGet(); throw ServiceDown(key, downMessage) }
        // Pasó el minuto: una sola llamada de prueba; las demás siguen recibiendo el aviso hasta saber si contesta.
        trial = true
        true
    }

    private fun endTrial() = synchronized(this) { trial = false }

    private fun success() = synchronized(this) {
        if (openUntil != 0L) log.info("{} volvió a contestar", label)
        failures = 0; openUntil = 0L; trial = false
    }

    private fun failure(why: String) {
        val opened = synchronized(this) {
            val now = owner.clock()
            if (now - lastFailure > windowMs) failures = 0
            failures++
            lastFailure = now
            if (trial || failures >= failuresToOpen) {
                val first = openUntil == 0L
                openUntil = now + openMs; trial = false; openedAt = now
                first
            } else null
        }
        if (opened != null) {
            log.warn("{} no contesta ({} fallas seguidas; la última: {}): se corta por {} s", label, failures, why.take(200), openMs / 1000)
            if (opened) runCatching { owner.onOpen(this) }
        }
    }

    fun info(): ServiceInfo = synchronized(this) {
        val now = owner.clock()
        val state = when {
            openUntil == 0L -> "cerrado"
            now < openUntil -> "abierto"
            else -> "probando"
        }
        ServiceInfo(key, label, state, busy.get(), max, failures, openedAt, rejectedCount.get())
    }
}

/** Los servicios de afuera del servidor y sus filas (para Vigilancia), con las reglas de cuándo avisar. */
class Salidas(val clock: () -> Long = System::currentTimeMillis) {
    private val guards = ConcurrentHashMap<String, Guard>()
    private val queues = ConcurrentHashMap<String, () -> QueueInfo?>()

    /** Lo pone el servidor: por qué no se puede llamar afuera desde este hilo ahora (null = se puede). */
    @Volatile var forbidden: () -> String? = { null }

    /** Lo pone el servidor: un servicio se acaba de cortar (aviso en Vigilancia). */
    @Volatile var onOpen: (Guard) -> Unit = {}

    /** El servicio [key] (se crea la primera vez con estos datos). */
    fun guard(key: String, label: String, max: Int, downMessage: String, isDown: (Throwable) -> Boolean = ::transportDown, waitMs: Long = 2_000): Guard =
        guards.computeIfAbsent(key) { Guard(key, label, max, downMessage, this, isDown, waitMs = waitMs) }

    /** Una fila que se muestra en Vigilancia (null si todavía no existe). */
    fun queue(name: String, info: () -> QueueInfo?) { queues[name] = info }

    fun services(): List<ServiceInfo> = guards.values.map { it.info() }.sortedBy { it.name }
    fun queues(): List<QueueInfo> = queues.values.mapNotNull { runCatching { it() }.getOrNull() }.sortedBy { it.name }

    /** Los avisos de Vigilancia: "colas" si una fila se atrasa; "servicios" si un servicio está cortado o se cortó hace poco. */
    fun problems(now: Long = clock(), q: List<QueueInfo> = queues(), sv: List<ServiceInfo> = services()): Map<String, Pair<String, String>> {
        val out = linkedMapOf<String, Pair<String, String>>()
        val late = q.filter { it.waiting + it.saved > BACKLOG || it.oldestMs > OLD_MS }
        if (late.isNotEmpty()) out["colas"] = ("Se atrasaron " + names(late.map { it.label.lowercase() })) to
            late.joinToString("\n") { "${it.label}: ${it.waiting + it.saved} por salir" + (if (it.oldestMs > 0) ", el más viejo de hace ${it.oldestMs / 60_000} min" else "") } +
            "\nSalen solos cuando el servicio vuelva a contestar. Si sigue, revisa el registro del servidor."
        val down = sv.filter { it.state != "cerrado" || (it.openedAt > 0 && now - it.openedAt < RECENT_MS) }
        if (down.isNotEmpty()) out["servicios"] = ((if (down.size == 1) "No contesta: " else "No contestan: ") + names(down.map { it.label })) to
            down.joinToString("\n") { "${it.label}: " + (if (it.state == "abierto") "cortado ahora" else if (it.state == "probando") "probando si ya contesta" else "volvió a contestar") +
                " (se cortó a las ${hm(it.openedAt)})" } +
            "\nMientras está cortado, quien intenta usarlo ve \"no está contestando ahora; intenta en un minuto\" y el servidor sigue atendiendo a los demás."
        return out
    }

    companion object {
        /** Más que esto en una fila es un atraso. */
        const val BACKLOG = 500
        /** Algo esperando más que esto en una fila es un atraso. */
        const val OLD_MS = 15 * 60_000L
        /** Un servicio que se cortó hace menos de esto sigue saliendo en Vigilancia (la revisión es cada 5 minutos). */
        const val RECENT_MS = 15 * 60_000L

        const val BANK_DOWN = "El banco no está contestando ahora; intenta en un minuto"
        const val MAIL_DOWN = "El correo no está saliendo ahora; intenta en un minuto"
        const val WHATSAPP_DOWN = "WhatsApp no está contestando ahora; intenta en un minuto"
        const val DGII_DOWN = "La DGII no está contestando ahora; intenta en un minuto"

        /** No contesta: se cortó, venció el tiempo o no hubo conexión. Un problema del certificado de cliente no cuenta (es de un negocio). */
        fun transportDown(e: Throwable): Boolean = e is IOException && e !is javax.net.ssl.SSLException

        private fun names(list: List<String>): String = when (list.size) {
            0 -> ""; 1 -> list[0]; else -> list.dropLast(1).joinToString(", ") + " y " + list.last()
        }

        private fun hm(t: Long): String = java.time.Instant.ofEpochMilli(t).atZone(Tenants.ZONE).toLocalTime().let { String.format("%d:%02d", it.hour, it.minute) }
    }
}

/**
 * Trabajos de fondo que salen de un pedido y que el equipo no tiene que esperar (el recibo por WhatsApp de un cobro, "equipo
 * listo", borrar una tarjeta en el banco, el aviso de Vigilancia). Unos pocos hilos y una fila de [capacity]: si se llena, lo
 * nuevo se descarta con una nota en el registro (son avisos; los datos ya quedaron guardados).
 */
class Fondo(threads: Int = 4, private val capacity: Int = 1_000) {
    private val log = LoggerFactory.getLogger("fondo")
    private val n = AtomicInteger()
    private val dropped = AtomicLong()

    private class Job(val what: String, val at: Long, val block: () -> Unit) : Runnable { override fun run() = block() }

    private val pool = ThreadPoolExecutor(threads, threads, 60, TimeUnit.SECONDS, LinkedBlockingQueue(capacity)) { r ->
        Thread(r, "fondo-${n.incrementAndGet()}").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }

    /** Pone el trabajo en la fila. false si no cupo o el servidor se está apagando. */
    fun run(what: String, block: () -> Unit): Boolean = try {
        pool.execute(Job(what, System.currentTimeMillis()) { runCatching(block).onFailure { log.warn("Trabajo de fondo «{}» falló", what, it) } })
        true
    } catch (e: RejectedExecutionException) {
        dropped.incrementAndGet()
        log.warn("Trabajo de fondo «{}» descartado: la fila está llena o el servidor se está apagando", what)
        false
    }

    fun info(): QueueInfo {
        val head = pool.queue.peek() as? Job
        return QueueInfo("fondo", "Recibos y avisos de fondo", pool.queue.size + pool.activeCount, 0,
            head?.let { (System.currentTimeMillis() - it.at).coerceAtLeast(0) } ?: 0, dropped.get())
    }

    /** Para las pruebas: espera a que terminen todos los trabajos puestos (también uno recién puesto que aún no empezó). */
    fun drain(timeoutMs: Long = 10_000) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end && pool.completedTaskCount < pool.taskCount) Thread.sleep(20)
    }

    /** Al apagar: no recibe más y espera hasta [waitMs] lo que está en curso. Devuelve cuántos quedaron sin hacer. */
    fun stop(waitMs: Long): Int {
        pool.shutdown()
        if (!pool.awaitTermination(waitMs, TimeUnit.MILLISECONDS)) {
            val left = pool.shutdownNow()
            if (left.isNotEmpty()) log.warn("Al apagar quedaron {} trabajos de fondo sin hacer: {}", left.size, left.mapNotNull { (it as? Job)?.what }.distinct().joinToString())
            return left.size
        }
        return 0
    }
}
