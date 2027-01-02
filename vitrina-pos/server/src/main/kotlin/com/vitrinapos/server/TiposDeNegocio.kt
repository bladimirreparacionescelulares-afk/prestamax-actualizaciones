package com.vitrinapos.server

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessFeatures
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Feature
import com.vitrinapos.data.FeatureCtx
import com.vitrinapos.data.Op
import com.vitrinapos.data.Repository
import com.vitrinapos.data.TypeFit
import com.vitrinapos.net.Entitlements
import org.slf4j.LoggerFactory

/**
 * La regla única de qué ve cada tipo de negocio ([BusinessFeatures], la tabla aprobada) en la nube:
 *  - [fitBusinessTypes]: los negocios que ya existen se ajustan una sola vez (se apaga lo que no les corresponde y no tiene
 *    datos ni es extra; ver [TypeFit]). Lo hace la nube, en la base de cada negocio, al arrancar: así no lo hacen sus equipos.
 *  - [foreignModule]: una operación de un módulo que el negocio no ve (un spa creando una orden de taller desde un equipo de
 *    antes) no entra.
 *  - [dropForeignModules]: encender desde un equipo un módulo que su tipo no ve (sin datos ni extra) no tiene efecto.
 */
object TiposDeNegocio {
    /** La marca de la nube: ya se revisaron todos los negocios. */
    const val DONE = "migrado.tipos-de-negocio"
    private val log = LoggerFactory.getLogger("tipos")

    /** Los módulos que la nube cuida por operación (los propios de un tipo y los que se venden aparte). */
    private val GUARDED = setOf(Feature.TALLER, Feature.IMEI, Feature.FIADOS, Feature.QUOTES, Feature.SPA, Feature.CARWASH, Feature.PHARMA, Feature.INSURANCE)

    /**
     * Ajusta todos los negocios (una sola vez; cada negocio guarda además su propia marca, así un arranque cortado a la mitad
     * sigue donde iba sin repetir). Devuelve negocio → lo que se apagó.
     */
    fun fitBusinessTypes(server: VitrinaServer): Map<Long, List<Feature>> {
        val control = server.control
        if (control.setting(DONE) == "1") return emptyMap()
        val done = linkedMapOf<Long, List<Feature>>()
        control.allBusinesses().filter { server.tenants.exists(it.id) }.forEach { b ->
            runCatching {
                val extras = server.entitlements(b.id).extras
                val off = server.tenants.use(b.id) { TypeFit.run(it, extras) }
                if (off.isEmpty()) return@runCatching
                done[b.id] = off
                log.info("Tipo de negocio: en el negocio {} ({}) se apagó {} (no corresponde a su tipo, sin datos ni extra)", b.id, b.name, off.joinToString(", ") { it.title })
                control.adminLog("Módulos ajustados al tipo", "negocio ${b.id} · ${off.joinToString(", ") { it.title }} (sin datos ni extra; no se borró nada)")
            }.onFailure { log.warn("No se pudo ajustar el tipo del negocio {}: {}", b.id, it.message) }
        }
        control.setSetting(DONE, "1")
        return done
    }

    private fun ctx(repo: Repository, s: AppSettings, ent: Entitlements, used: Lazy<Set<Feature>>, f: Feature): FeatureCtx {
        // Solo se mira de qué tiene datos si hace falta (lo que su tipo trae o lo comprado como extra entra sin preguntar).
        val quick = FeatureCtx(s, extras = ent.extras)
        return if (BusinessFeatures.offered(quick, f)) quick else quick.copy(used = used.value)
    }

    /** El módulo de la operación que su tipo de negocio no ve (null = entra). [module]: el que pide la operación en el plan. */
    fun foreignModule(repo: Repository, ent: Entitlements, module: String): Feature? {
        val f = GUARDED.firstOrNull { it.planKey == module } ?: return null
        val s = repo.currentSettings()
        if (BusinessType.of(s.businessType) == null) return null
        val used = lazy { TypeFit.used(repo) }
        return f.takeUnless { BusinessFeatures.offered(ctx(repo, s, ent, used, f), f) }
    }

    /**
     * Quita de un cambio de configuración el encender un módulo que su tipo no ve (lo manda un equipo de antes o con la
     * configuración vieja). Si el mismo cambio trae el tipo nuevo (Configuración → tipo de negocio), se mira con ese.
     */
    fun dropForeignModules(repo: Repository, ent: Entitlements, op: Op.SaveSettings): Op.SaveSettings {
        val keys = BusinessFeatures.FIT.associateBy { BusinessFeatures.settingKey(it) }
        if (op.values.none { (k, v) -> v == "true" && k in keys }) return op
        val now = repo.currentSettings()
        val s = op.values["businessType"]?.let { now.copy(businessType = it) } ?: now
        if (BusinessType.of(s.businessType) == null) return op
        val used = lazy { TypeFit.used(repo) }
        return op.copy(values = op.values.filterNot { (k, v) ->
            val f = keys[k] ?: return@filterNot false
            v == "true" && !BusinessFeatures.offered(ctx(repo, s, ent, used, f), f)
        })
    }
}
