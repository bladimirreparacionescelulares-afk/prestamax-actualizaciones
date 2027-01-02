package com.vitrinapos.server

import com.vitrinapos.AppInfo
import org.slf4j.LoggerFactory
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.management.ThreadInfo
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Volcado de hilos para saber por qué el servidor se trabó (incidente del 11/12: el servidor siguió vivo pero dejó de
 * contestar y no se apagaba). Cada hilo con su pila completa, qué candado espera y quién lo tiene, y los que se esperan
 * entre sí (abrazo mortal). Se guarda en DATA_DIR/diagnostico (en el Droplet: /var/lib/vitrina/diagnostico).
 */
object ThreadDump {
    private val log = LoggerFactory.getLogger("diagnostico")
    private val FILE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(Tenants.ZONE)
    private val TEXT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(Tenants.ZONE)

    /** Fecha y hora de República Dominicana para mostrar. */
    fun drTime(ms: Long): String = TEXT_TIME.format(Instant.ofEpochMilli(ms))

    /** El volcado completo como texto. [extra]: datos del servidor (grupos de conexiones, bases abiertas…). */
    fun text(reason: String, extra: String = "", now: Long = System.currentTimeMillis()): String {
        val mx = ManagementFactory.getThreadMXBean()
        val infos = mx.dumpAllThreads(mx.isObjectMonitorUsageSupported, mx.isSynchronizerUsageSupported)
        val deadlocked = runCatching { mx.findDeadlockedThreads() }.getOrNull()?.toSet().orEmpty()
        val rt = Runtime.getRuntime()
        return buildString {
            append("Volcado de hilos de Vitrina POS ").append(AppInfo.VERSION).append(" — ").append(drTime(now)).append(" (hora de RD)\n")
            append("Motivo: ").append(reason).append('\n')
            append("Memoria de Java: ").append((rt.totalMemory() - rt.freeMemory()) / 1_048_576).append(" MB usados de ")
                .append(rt.maxMemory() / 1_048_576).append(" MB · ").append(infos.size).append(" hilos\n")
            if (extra.isNotBlank()) append(extra.trimEnd()).append('\n')
            if (deadlocked.isNotEmpty()) {
                append("\n*** ABRAZO MORTAL (deadlock): estos hilos se esperan entre sí ***\n")
                infos.filter { it.threadId in deadlocked }.forEach { append("  \"").append(it.threadName).append("\" espera ").append(it.lockName)
                    .append(" que tiene \"").append(it.lockOwnerName).append("\"\n") }
            }
            // Primero los que esperan un candado (lo más útil), después el resto.
            val ordered = infos.sortedWith(compareBy<ThreadInfo> { if (it.threadState == Thread.State.BLOCKED) 0 else 1 }.thenBy { it.threadName })
            for (t in ordered) { append('\n'); appendThread(t) }
        }
    }

    private fun StringBuilder.appendThread(t: ThreadInfo) {
        append('"').append(t.threadName).append("\" #").append(t.threadId)
        if (t.isDaemon) append(" daemon")
        append(" ").append(t.threadState)
        if (t.lockName != null) {
            append(" esperando ").append(t.lockName)
            if (t.lockOwnerName != null) append(" que tiene \"").append(t.lockOwnerName).append("\" #").append(t.lockOwnerId)
        }
        if (t.isInNative) append(" (en código nativo: E/S de red, disco o base)")
        append('\n')
        val monitors = t.lockedMonitors.groupBy { it.lockedStackDepth }
        t.stackTrace.forEachIndexed { i, f ->
            append("    at ").append(f).append('\n')
            monitors[i]?.forEach { m -> append("    - tiene el candado ").append(m.className).append('@').append(Integer.toHexString(m.identityHashCode)).append('\n') }
        }
        if (t.lockedSynchronizers.isNotEmpty())
            append("    Candados (java.util.concurrent) que tiene: ").append(t.lockedSynchronizers.joinToString { "${it.className}@${Integer.toHexString(it.identityHashCode)}" }).append('\n')
    }

    /**
     * Escribe el volcado en [dir] como "<prefijo>-<fecha RD>.txt" y deja solo los [keep] más nuevos con ese prefijo.
     * Nunca lanza: si no se puede escribir, lo dice en el registro.
     */
    fun write(dir: File, reason: String, extra: String = "", prefix: String = "hilos", keep: Int = 10, now: Long = System.currentTimeMillis()): File? = runCatching {
        dir.mkdirs()
        var f = File(dir, "$prefix-${FILE_TIME.format(Instant.ofEpochMilli(now))}.txt")
        var n = 2
        while (f.exists()) f = File(dir, "$prefix-${FILE_TIME.format(Instant.ofEpochMilli(now))}-${n++}.txt")
        f.writeText(text(reason, extra, now))
        dir.listFiles { x -> x.isFile && x.name.startsWith("$prefix-") && x.name.endsWith(".txt") }
            ?.sortedByDescending { it.name.removeSuffix(".txt") }?.drop(keep)?.forEach { it.delete() } // el nombre lleva la fecha: ordena solo
        f
    }.onFailure { log.error("No se pudo escribir el volcado de hilos en {}", dir, it) }.getOrNull()
}

/**
 * Vigía interno (después del incidente del 11/12): cada [periodMs] hace unas pruebas pequeñas (contestar /salud, que haya
 * hilos libres para atender pedidos, que la base central dé una conexión). Cada prueba corre en su propio hilo con un
 * tiempo límite, así una prueba trabada nunca traba al vigía. Si alguna lleva más de [stuckMs] sin pasar, escribe un
 * volcado de hilos en [dir] (uno por incidente, a lo más cada 10 minutos) y deja una línea WARN que dice dónde quedó.
 */
class Autovigia(
    private val dir: File,
    private val checks: List<Check>,
    private val periodMs: Long = 30_000,
    private val stuckMs: Long = 60_000,
    private val checkTimeoutMs: Long = 10_000,
    /** Datos del servidor para el volcado (grupos de conexiones, hilos de pedidos, bases abiertas). */
    private val info: () -> String = { "" },
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    class Check(val name: String, val run: () -> Unit)

    private val log = LoggerFactory.getLogger("autovigia")
    private class State(val check: Check, val pool: ExecutorService) {
        var pending: Future<*>? = null
        var startedAt = 0L
        var badSince: Long? = null
        var lastError = ""
    }
    private val states = checks.map { c ->
        State(c, Executors.newSingleThreadExecutor { r -> Thread(r, "autovigia-${c.name}").apply { isDaemon = true } })
    }
    private var executor: ScheduledExecutorService? = null
    private var incident = false
    private var lastDumpAt = 0L

    /** El último volcado escrito (para las pruebas y el registro). */
    @Volatile var lastDump: File? = null
        private set

    /** Una vuelta: corre las pruebas y, si alguna está trabada hace rato, escribe el volcado. Devuelve las que fallan. */
    @Synchronized
    fun tick(): List<String> {
        val now = clock()
        // Se lanzan todas a la vez (una trabada no retrasa a las demás) y después se espera a cada una con el mismo límite.
        for (s in states) if (s.pending?.isDone != false) {
            s.startedAt = now
            s.pending = runCatching { s.pool.submit { s.check.run() } }.getOrNull()
        }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(checkTimeoutMs)
        for (s in states) {
            val f = s.pending ?: continue
            val ok = try {
                f.get(maxOf(0L, deadline - System.nanoTime()), TimeUnit.NANOSECONDS); true
            } catch (e: TimeoutException) {
                s.lastError = "sin respuesta hace ${(clock() - s.startedAt) / 1000} s"; false
            } catch (e: Exception) {
                s.lastError = (e.cause ?: e).toString().take(300); false
            }
            if (ok) { s.badSince = null; s.lastError = "" } else if (s.badSince == null) s.badSince = s.startedAt
        }
        val stuck = states.filter { s -> s.badSince?.let { now - it >= stuckMs } == true }
        if (stuck.isEmpty()) {
            if (incident) log.info("El servidor vuelve a responder bien (vigía interno)")
            incident = false
            return states.filter { it.badSince != null }.map { it.check.name }
        }
        if (!incident || now - lastDumpAt >= 10 * 60_000L) {
            val reason = "El vigía interno ve pruebas trabadas: " + stuck.joinToString("; ") { s ->
                "${s.check.name} (falla desde el ${ThreadDump.drTime(s.badSince!!)}: ${s.lastError})"
            }
            val extra = runCatching { info() }.getOrElse { "No se pudieron leer los datos del servidor: $it" }
            val f = ThreadDump.write(dir, reason, extra)
            lastDump = f
            lastDumpAt = now
            log.warn("{}. Volcado de hilos en {}", reason, f?.path ?: "(no se pudo escribir)")
        }
        incident = true
        return stuck.map { it.check.name }
    }

    fun start() {
        executor = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "autovigia").apply { isDaemon = true } }.also {
            it.scheduleWithFixedDelay({ runCatching { tick() }.onFailure { e -> log.error("Falló el vigía interno", e) } }, periodMs, periodMs, TimeUnit.MILLISECONDS)
        }
    }

    override fun close() {
        executor?.shutdownNow()
        states.forEach { it.pool.shutdownNow() }
    }
}
