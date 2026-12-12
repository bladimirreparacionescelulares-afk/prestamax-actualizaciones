package com.vitrinapos.server

import app.cash.sqldelight.db.QueryResult
import com.vitrinapos.data.Ponchador
import com.vitrinapos.data.Repository
import org.slf4j.LoggerFactory

/**
 * 1.87 · módulos nuevos (V18). Bancos, áreas, cobrar en caja, báscula, ponchador y Recursos Humanos venían en todos los
 * planes; ahora separan los planes. Un negocio que ya usa una de esas partes y cuyo plan no la trae la conserva como
 * módulo extra sin costo ("heredado"): nadie pierde nada sin aviso. Se hace una sola vez, al arrancar, después de la
 * migración (los datos de cada negocio están en su propia base, no en la central). Queda en el registro y en el panel →
 * Actividad.
 */
object ModulosNuevos {
    const val DONE = "migrado.modulos-187"
    private val log = LoggerFactory.getLogger("modulos")

    /** Qué partes nuevas usa el negocio, según sus datos. */
    fun inUse(repo: Repository): Set<String> {
        val st = repo.currentSettings()
        fun count(sql: String): Long = runCatching {
            repo.driver.executeQuery(null, sql, { c -> c.next(); QueryResult.Value(c.getLong(0) ?: 0L) }, 0).value
        }.getOrDefault(0L)
        return buildSet {
            // Cuentas de banco (la caja es de todos los planes).
            if (count("SELECT count(*) FROM bankAccount WHERE kind = 'BANCO'") > 0) add(Modules.BANKS)
            if (st.areasOn || count("SELECT count(*) FROM area") > 0) add(Modules.AREAS)
            if (st.ordersOn || count("SELECT count(*) FROM saleOrder") > 0) add(Modules.ORDERS)
            // La báscula conectada es un ajuste de cada equipo (no llega a la nube): cuentan los productos preparados para
            // pesarse con ella (tara, peso mínimo o "pesable").
            if (count("SELECT count(*) FROM product WHERE weighQuick = 1 OR weighTare > 0 OR weighMin > 0") > 0) add(Modules.SCALE)
            if (Ponchador.stations(st.ponchadores).isNotEmpty() || count("SELECT count(*) FROM timeClock WHERE station <> ''") > 0) add(Modules.PONCHADOR)
            // Recursos Humanos: nómina, préstamos o avances, permisos o vacaciones, horas extras, TSS/IR-3 o liquidaciones.
            if (count("SELECT (SELECT count(*) FROM payroll) + (SELECT count(*) FROM advance) + (SELECT count(*) FROM vacation) + " +
                    "(SELECT count(*) FROM hrOvertime) + (SELECT count(*) FROM govPayment) + (SELECT count(*) FROM severance)") > 0) add(Modules.HR)
        }
    }

    /**
     * Revisa todos los negocios (una sola vez) y da como extra, sin costo, lo que usan y su plan no trae.
     * Devuelve lo que se dio: negocio → módulos.
     */
    fun grandfather(server: VitrinaServer): Map<Long, List<String>> {
        val control = server.control
        if (control.setting(DONE) == "1") return emptyMap()
        val given = linkedMapOf<Long, List<String>>()
        control.allBusinesses().filter { server.tenants.exists(it.id) }.forEach { b ->
            runCatching {
                val have = server.entitlements(b.id).modules
                val missing = server.tenants.use(b.id) { inUse(it) }.filter { it !in have }.sorted()
                if (missing.isEmpty()) return@runCatching
                missing.forEach { control.addExtraModule(b.id, it, 0) }
                given[b.id] = missing
                val names = missing.joinToString(", ") { Modules.labels[it] ?: it }
                log.info("Módulos heredados (1.87): el negocio {} ({}) ya usaba {} y su plan no lo trae: queda como extra sin costo", b.id, b.name, names)
                control.adminLog("Módulos heredados", "negocio ${b.id} · ${missing.joinToString(", ")} (ya los usaba; extra sin costo)")
            }.onFailure { log.warn("No se pudo revisar los módulos nuevos del negocio {}: {}", b.id, it.message) }
        }
        control.setSetting(DONE, "1")
        log.info("Módulos nuevos (1.87): {} negocios conservan partes como extra", given.size)
        return given
    }
}
