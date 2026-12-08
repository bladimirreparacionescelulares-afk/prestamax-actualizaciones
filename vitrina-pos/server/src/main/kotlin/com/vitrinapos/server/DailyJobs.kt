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
 * Ahora cada tarea anota cuándo corrió por última vez (en la base central, "tarea.<nombre>.ultima") y se revisa cada
 * pocos minutos: le toca si no ha corrido desde la última hora de la noche ([hour]) y nunca dos veces en menos de [minGapMs]
 * (20 horas). Así, si el servidor estuvo apagado, la tarea corre al arrancar, y después vuelve sola a su hora de la noche.
 * Todas corren en un solo hilo, una detrás de otra: una copia nunca se cruza con otra tarea.
 */
class DailyJobs(
    private val get: (String) -> String?,
    private val set: (String, String) -> Unit,
    private val zone: ZoneId = Tenants.ZONE,
    private val hour: Int = 3,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    class Job(val name: String, val lastFallback: () -> Long, val run: () -> Unit)

    private val log = LoggerFactory.getLogger("tareas")
    private val jobs = mutableListOf<Job>()
    private var executor: ScheduledExecutorService? = null
    val minGapMs = 20 * 3_600_000L

    /** Agrega una tarea. [lastFallback]: cuándo corrió antes de que existiera esta anotación (para no repetirla al actualizar). */
    fun add(name: String, lastFallback: () -> Long = { 0L }, run: () -> Unit) { jobs += Job(name, lastFallback, run) }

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

    fun due(job: Job, now: Long): Boolean {
        val last = lastRun(job)
        return last < lastSlot(now) && now - last >= minGapMs
    }

    /** Corre, una por una, las tareas a las que les toca. Devuelve los nombres de las que corrieron. */
    @Synchronized
    fun runDue(): List<String> {
        val done = mutableListOf<String>()
        for (job in jobs) {
            if (!due(job, clock())) continue
            log.info("Tarea de la noche: {}", job.name)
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
}
