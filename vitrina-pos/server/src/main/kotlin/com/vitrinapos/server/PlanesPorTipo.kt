package com.vitrinapos.server

import com.vitrinapos.data.BusinessFeatures
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.TypeFit
import org.slf4j.LoggerFactory

/**
 * Limpieza de los planes de masajes y lavadero (regla única de qué ve cada tipo): V18 les sumó a todos áreas, cobrar en
 * caja y báscula, y venían con etiquetas, que su tipo no ve nunca. Se quitan de esos planes una sola vez, al arrancar.
 * Antes, un negocio en uno de esos planes (o con la bajada a uno de ellos programada) que ya usa algo de eso lo conserva
 * como módulo extra sin costo: nadie pierde nada. Queda en el registro y en el panel → Actividad. Lo que el dueño de
 * Vitrina POS le vuelva a sumar a un plan en el panel después no se toca (es una sola vez).
 */
object PlanesPorTipo {
    const val DONE = "migrado.planes-por-tipo-1115"
    private val log = LoggerFactory.getLogger("planes")
    private val KINDS = setOf("SPA", "CARWASH")

    /** Lo que sobra en cada plan de masajes y lavadero: plan → módulos que su tipo no ve. */
    fun leftovers(control: ControlStore): Map<String, List<String>> = control.plans().filter { it.kind in KINDS }.associate { p ->
        val keep = BusinessFeatures.planIncludes(BusinessType.of(p.kind), p.modules).toSet()
        p.id to p.modules.filter { it !in keep }
    }.filterValues { it.isNotEmpty() }

    fun run(server: VitrinaServer): Map<String, List<String>> {
        val control = server.control
        if (control.setting(DONE) == "1") return emptyMap()
        val gone = leftovers(control)
        if (gone.isNotEmpty()) {
            // Primero, quien ya usa algo de eso lo conserva como extra.
            control.allBusinesses().filter { server.tenants.exists(it.id) }.forEach { b ->
                runCatching {
                    val sub = control.subscription(b.id) ?: return@runCatching
                    val losing = listOfNotNull(sub.planId, sub.scheduledPlan).flatMap { gone[it].orEmpty() }.toSet()
                    if (losing.isEmpty()) return@runCatching
                    val used = server.tenants.use(b.id) { r -> ModulosNuevos.inUse(r) + TypeFit.used(r).mapNotNull { it.planKey } }
                    val have = control.extraModules(b.id).toSet()
                    val keep = losing.filter { it in used && it !in have }.sorted()
                    if (keep.isEmpty()) return@runCatching
                    keep.forEach { control.addExtraModule(b.id, it, 0) }
                    log.info("Planes por tipo: el negocio {} ({}) ya usaba {}: queda como extra sin costo", b.id, b.name, keep)
                    control.adminLog("Módulos heredados", "negocio ${b.id} · ${keep.joinToString(", ")} (ya los usaba; su plan ya no los trae; extra sin costo)")
                }.onFailure { log.warn("No se pudo revisar el negocio {} para limpiar los planes: {}", b.id, it.message) }
            }
            gone.forEach { (plan, modules) ->
                modules.forEach { control.setPlanModule(plan, it, false) }
                control.adminLog("Plan ajustado al tipo de negocio", "$plan · sin ${modules.joinToString(", ")} (su tipo no los ve)")
            }
            control.allBusinesses().forEach { control.planTouched(it.id) }
        }
        control.setSetting(DONE, "1")
        log.info("Planes por tipo: {}", gone.ifEmpty { "nada que limpiar" })
        return gone
    }
}
