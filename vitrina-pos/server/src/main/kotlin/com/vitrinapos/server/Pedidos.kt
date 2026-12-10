package com.vitrinapos.server

import com.vitrinapos.data.Repository
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Vender y cobrar en caja: los pedidos que pasan su hora de vencer se anulan solos en la nube (se libera lo apartado y
 * queda en la actividad). Se revisa:
 * - al pedir cambios un equipo del negocio (como mucho cada [CHECK_MS]): así la caja ve al momento que venció;
 * - cada minuto, en los negocios que crearon pedidos en las últimas 24 horas, aunque no haya ningún equipo abierto.
 * En la red del local lo mismo lo hace el equipo principal (ver Repository.expireOrdersDue).
 */
class OrderExpiry(private val tenants: Tenants) {
    private val log = LoggerFactory.getLogger("pedidos")
    private val lastCheck = ConcurrentHashMap<Long, Long>()
    /** Negocios con pedidos recientes y cuándo se vio el último. */
    private val active = ConcurrentHashMap<Long, Long>()

    private val sweeper by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "pedidos").apply { isDaemon = true } }.also { ex ->
            ex.scheduleWithFixedDelay({ runCatching { sweepAll() }.onFailure { log.error("Falló la revisión de pedidos", it) } }, 1, 1, TimeUnit.MINUTES)
        }
    }

    /** Un pedido nuevo (o una consulta de un equipo) de este negocio: que se revise. */
    fun touch(biz: Long, repo: Repository, now: Long = System.currentTimeMillis()) {
        if (!repo.currentSettings().ordersOn && !hasOpen(repo)) return
        active[biz] = now
        sweeper
        val last = lastCheck[biz] ?: 0L
        if (now - last < CHECK_MS) return
        lastCheck[biz] = now
        runCatching { repo.expireOrdersDue(now) }.onFailure { log.warn("No se pudieron vencer los pedidos del negocio {}: {}", biz, it.message) }
    }

    private fun hasOpen(repo: Repository) = repo.db.saleOrderQueries.open().executeAsList().isNotEmpty()

    /** Revisa los negocios con pedidos recientes. Devuelve cuántos pedidos vencieron. */
    fun sweepAll(now: Long = System.currentTimeMillis()): Int {
        var n = 0
        for ((biz, seen) in active.entries.toList()) {
            if (now - seen > 24 * 3_600_000L) { active.remove(biz); continue }
            n += runCatching { tenants.use(biz) { it.expireOrdersDue(now) } }.getOrDefault(0)
        }
        return n
    }

    companion object {
        const val CHECK_MS = 30_000L
    }
}
