package com.vitrinapos.server

import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Tareas de cada noche (copias, avisos de vencimiento, compactación...). Antes corrían una vez a las 3:00 a. m.:
 * si el servidor estaba apagado a esa hora, ese día no había avisos; y si arrancaba poco antes de las 3:00, hacía dos copias seguidas.
 *
 * Cada tarea anota cuándo corrió por última vez (en la base central, "tarea.<nombre>.ultima") y se revisa cada pocos
 * minutos. Le toca a las 3:00 ([hour], hora de RD) si no ha corrido desde entonces: así vuelve siempre a su hora, aunque
 * la noche anterior haya corrido tarde (antes exigía 20 horas entre una y otra, y después de un reinicio la hora se
 * corría: las copias llegaron a hacerse a las 7:37 de la mañana).
 *  - Una corrida en las [minGapMs] (2 horas) antes de las 3:00 ya vale por esa noche: el servidor que arranca a las 2:50
 *    y se pone al día no repite todo a las 3:00.
 *  - Si el servidor estuvo apagado a las 3:00, la tarea corre al arrancar (puesta al día)...
 *  - ...salvo las pesadas (las copias) en horas de trabajo ([busyFrom] a [busyTo], 7:00 a 22:00): esas esperan a las
 *    3:00 siguientes, a menos que la última que salió bien tenga más de [overdueMs] (30 horas): entonces corren ya.
 * Todas corren en un solo hilo, una detrás de otra: una copia nunca se cruza con otra tarea.
 */
class DailyJobs(
    private val get: (String) -> String?,
    private val set: (String, String) -> Unit,
    private val zone: ZoneId = Tenants.ZONE,
    private val hour: Int = 3,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * [heavy]: pesada (no se pone al día en horas de trabajo). [lastOk]: cuándo salió bien por última vez (para las
     * pesadas; por defecto, la última vez que corrió).
     */
    class Job(val name: String, val lastFallback: () -> Long, val heavy: Boolean = false, val lastOk: (() -> Long)? = null, val run: () -> Unit)

    private val log = LoggerFactory.getLogger("tareas")
    private val jobs = mutableListOf<Job>()
    private var executor: ScheduledExecutorService? = null
    /** Una corrida en este rato antes de las 3:00 ya cuenta por esa noche (no se repite enseguida). */
    val minGapMs = MIN_GAP_MS
    val overdueMs = OVERDUE_MS
    val busyFrom = 7
    val busyTo = 22

    /** Agrega una tarea. [lastFallback]: cuándo corrió antes de que existiera esta anotación (para no repetirla al actualizar). */
    fun add(name: String, lastFallback: () -> Long = { 0L }, heavy: Boolean = false, lastOk: (() -> Long)? = null, run: () -> Unit) {
        jobs += Job(name, lastFallback, heavy, lastOk, run)
    }

    private fun key(name: String) = "tarea.$name.ultima"

    fun lastRun(job: Job): Long =
        runCatching { get(key(job.name))?.toLongOrNull() }.getOrNull() ?: runCatching { job.lastFallback() }.getOrDefault(0L)

    /** La última vez que llegó la hora de la noche (hoy o ayer). */
    fun lastSlot(now: Long): Long {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        var slot = t.with(LocalTime.of(hour, 0))
        if (slot.isAfter(t)) slot = slot.minusDays(1)
        return slot.toInstant().toEpochMilli()
    }

    /** Horas de trabajo (hora de RD): una tarea pesada no se pone al día en este rato. */
    fun busy(now: Long): Boolean = Instant.ofEpochMilli(now).atZone(zone).hour.let { it in busyFrom until busyTo }

    fun due(job: Job, now: Long): Boolean {
        val last = lastRun(job)
        // Ya corrió esta noche (o justo antes de las 3:00, al arrancar el servidor): no se repite.
        if (last >= lastSlot(now) - minGapMs) return false
        if (!job.heavy || !busy(now)) return true
        // Puesta al día de una pesada en horas de trabajo: espera a las 3:00, salvo que la última buena ya sea muy vieja.
        val ok = runCatching { job.lastOk?.invoke() }.getOrNull() ?: last
        return now - ok > overdueMs
    }

    /** Corre, una por una, las tareas a las que les toca. Devuelve los nombres de las que corrieron. */
    @Synchronized
    fun runDue(): List<String> {
        val done = mutableListOf<String>()
        for (job in jobs) {
            val now = clock()
            if (!due(job, now)) continue
            log.info("Tarea de la noche: {}{}", job.name, if (now - lastSlot(now) > 30 * 60_000L) " (puesta al día)" else "")
            runCatching { job.run() }.onFailure { log.error("Falló la tarea {}", job.name, it) }
            // Se anota aunque falle: se vuelve a intentar en su próxima hora, no cada pocos minutos (la vigilancia avisa de las copias).
            runCatching { set(key(job.name), clock().toString()) }.onFailure { log.warn("No se pudo anotar la tarea {}: {}", job.name, it.message) }
            done += job.name
        }
        return done
    }

    /**
     * Arranca la revisión: la primera a los [firstDelayMinutes] (lo que no corrió mientras el servidor estaba apagado)
     * y después cada [periodMinutes]. Devuelve el hilo de las tareas: lo que se programe ahí nunca corre a la vez que ellas.
     */
    fun start(firstDelayMinutes: Long = 2, periodMinutes: Long = 10): ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tareas").apply { isDaemon = true } }.also {
            executor = it
            it.scheduleWithFixedDelay({ runCatching { runDue() }.onFailure { e -> log.error("Falló la revisión de tareas", e) } },
                firstDelayMinutes, periodMinutes, TimeUnit.MINUTES)
        }

    /** Deja de programar tareas; espera un poco a la que esté corriendo (sin cortarla). */
    fun stop(waitSeconds: Long = 5) {
        val e = executor ?: return
        e.shutdown()
        runCatching { if (!e.awaitTermination(waitSeconds, TimeUnit.SECONDS)) log.warn("Una tarea seguía corriendo al apagar el servidor") }
    }

    companion object {
        const val MIN_GAP_MS = 2 * 3_600_000L
        /** Si la última copia buena tiene más de esto, la copia corre aunque sea de día (la vigilancia avisa poco después). */
        const val OVERDUE_MS = 30 * 3_600_000L
    }
}
