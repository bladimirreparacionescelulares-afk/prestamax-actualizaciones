package com.vitrinapos.server

import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Envío a la DGII de todos los negocios de la nube, como un servicio del servidor (2.7d).
 * Antes cada negocio abierto tenía su propio envío y, al cerrarse su base (más de 200 abiertos), dejaba de enviar sin aviso.
 * Ahora cada negocio con algo pendiente queda anotado en su carpeta ([Tenants.markFiscal]); este despachador los recorre,
 * abre su base si hace falta (sin que se cierre mientras envía) y borra la marca cuando ya no le queda nada.
 */
class FiscalDispatcher(
    private val tenants: Tenants,
    /** Si el negocio tiene la facturación electrónica en su plan. */
    private val allowed: (Long) -> Boolean,
    threads: Int = 4,
) : AutoCloseable {
    private val log = LoggerFactory.getLogger("dgii")
    /** Cuándo le toca otra vuelta a cada negocio (más tarde si la DGII no responde). */
    private val nextAt = ConcurrentHashMap<Long, Long>()
    private val running = ConcurrentHashMap.newKeySet<Long>()
    private val pool = Executors.newFixedThreadPool(threads) { r -> Thread(r, "dgii-envio").apply { isDaemon = true } }
    private val clock = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "dgii-reloj").apply { isDaemon = true } }
    /** Se está apagando el servidor: no se empieza ningún envío nuevo. */
    @Volatile private var stopping = false

    fun start() { clock.scheduleWithFixedDelay({ runCatching { tick() }.onFailure { log.error("Despachador de la DGII", it) } }, 5, 5, TimeUnit.SECONDS) }

    /** Un negocio acaba de tener movimiento: se atiende en la próxima vuelta. */
    fun poke(businessId: Long) {
        tenants.markFiscal(businessId)
        nextAt.remove(businessId)
    }

    /** Reparte a los negocios anotados que ya les toca. Devuelve cuántos mandó a atender. */
    fun tick(now: Long = System.currentTimeMillis()): Int {
        var n = 0
        if (stopping) return 0
        for (id in tenants.fiscalMarked()) {
            if (now < (nextAt[id] ?: 0L)) continue
            if (!running.add(id)) continue
            n++
            pool.execute {
                // Si el servidor se está apagando, este negocio queda anotado y se atiende al volver a arrancar.
                if (stopping) { running.remove(id); return@execute }
                try { process(id, System.currentTimeMillis()) } catch (e: Exception) {
                    log.warn("Negocio {}: no se pudo enviar a la DGII: {}", id, e.message)
                    nextAt[id] = System.currentTimeMillis() + 60_000L
                } finally { running.remove(id) }
            }
        }
        return n
    }

    /** Atiende un negocio: envía lo que le toque y decide cuándo volver (o borra su marca si ya no tiene nada). */
    fun process(businessId: Long, now: Long = System.currentTimeMillis()) {
        if (!tenants.exists(businessId) || !allowed(businessId)) { tenants.clearFiscal(businessId); return }
        // La marca se quita antes de enviar: si llega una venta mientras tanto, la vuelve a poner y no se pierde.
        tenants.clearFiscal(businessId)
        tenants.use(businessId) { repo ->
            try {
                repo.fiscal.sendPending(now)
            } finally {
                if (repo.fiscal.hasWork(now)) { tenants.markFiscal(businessId); nextAt[businessId] = now + repo.fiscal.nextDelay() }
                else nextAt.remove(businessId)
            }
        }
    }

    override fun close() { stop(10) }

    /**
     * Al apagar el servidor: no empieza envíos nuevos y espera (hasta [waitSeconds]) a que terminen los que están en curso,
     * para no cortar un e-CF ya enviado a la DGII antes de guardar su respuesta. No se interrumpe a nadie.
     * Devuelve true si todos terminaron a tiempo.
     */
    fun stop(waitSeconds: Long = 20): Boolean {
        stopping = true
        clock.shutdownNow()
        pool.shutdown()
        val done = runCatching { pool.awaitTermination(waitSeconds, TimeUnit.SECONDS) }.getOrDefault(false)
        if (!done) log.warn("Un envío a la DGII seguía en curso al apagar; se revisa al volver a arrancar")
        return done
    }
}
