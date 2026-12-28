package com.vitrinapos.data

import com.vitrinapos.db.UsedSummary

/**
 * Los negocios que ya existen y tienen encendido algo que su tipo no ve nunca (un spa que antes fue tienda de celulares, una
 * configuración vieja con el taller y el IMEI encendidos): una sola vez se apaga lo que no le corresponde, si el negocio no
 * tiene datos de eso ni lo compró como extra, y se anota en la Actividad ("Se apagó Taller de reparación: no corresponde a
 * centro de masajes o spa"). No se borra ningún dato: si tiene datos de algo, lo sigue viendo y lo puede apagar él.
 *
 * Dónde corre (para que no lo hagan diez equipos a la vez ni pise cambios):
 *  - Negocio en la nube: en la nube, en la base del negocio, al arrancar (VitrinaServer.fitBusinessTypes). Los equipos
 *    reciben la configuración al sincronizar, como cualquier cambio; uno sin internet la recibe al volver.
 *  - Negocio sin nube: en el equipo que guarda los datos (el que trabaja solo o el principal de la red del local), al abrir.
 *    Un equipo conectado al principal o a la nube nunca lo hace.
 * La marca [DONE] queda en la base de ese mismo equipo (en "meta", que no viaja): se hace una vez. Cada módulo va en su
 * propia operación ([Op.FitModulesToType]) que al aplicarse vuelve a revisar, dentro de la transacción, que siga encendido,
 * que el tipo siga sin verlo y que no haya datos: si alguien lo encendió o cambió el tipo mientras tanto, no se toca.
 * Ningún equipo la manda ([OpRules.cloudOnly]): la aplica solo quien guarda los datos.
 */
object TypeFit {
    /** La marca de "ya se ajustó" en la base que guarda los datos del negocio. */
    const val DONE = "ajuste.tiposDeNegocio"

    /** De qué ya tiene datos el negocio (lo que tiene datos no se esconde ni se apaga solo). */
    fun used(repo: Repository): Set<Feature> = of(repo.db.usedQueries.usedSummary().executeAsOne())

    fun of(r: UsedSummary): Set<Feature> = buildSet {
        if (r.repairs) add(Feature.TALLER)
        if (r.serials) add(Feature.IMEI)
        if (r.variants) add(Feature.VARIANTS)
        if (r.fiados) add(Feature.FIADOS)
        if (r.quotes) add(Feature.QUOTES)
        if (r.envases) add(Feature.ENVASES)
        if (r.promos) add(Feature.PROMOS)
        if (r.recipes) add(Feature.RECIPES)
        if (r.areas) add(Feature.AREAS)
        if (r.orders) add(Feature.ORDERS)
        if (r.deliveries) add(Feature.DELIVERY)
        if (r.wholesale) add(Feature.WHOLESALE)
        if (r.packs) add(Feature.PACKS)
        if (r.spa) add(Feature.SPA)
        if (r.carwash) add(Feature.CARWASH)
        if (r.pharma) add(Feature.PHARMA)
        if (r.insurance) add(Feature.INSURANCE)
    }

    /** Lo que se apagaría ahora en este negocio ([extras]: los módulos extra del plan; null = sin nube). */
    fun pending(repo: Repository, extras: Collection<String>?): List<Feature> {
        val s = repo.currentSettings()
        val fiadosOn = Fiados.conf(repo.db.settingQueries.selectAll().executeAsList().associate { it.key to it.content }).on
        return BusinessFeatures.leftovers(FeatureCtx(s, fiadosOn = fiadosOn, extras = extras, used = used(repo)))
    }

    /**
     * Ajusta el negocio una sola vez (idempotente: con la marca [DONE] no hace nada). Devuelve lo que apagó. Solo lo llama
     * quien guarda los datos (ver arriba). [extras]: los módulos extra del plan (null = sin nube).
     */
    fun run(repo: Repository, extras: Collection<String>?): List<Feature> {
        if (repo.metaGet(DONE) == "1") return emptyList()
        val type = BusinessType.of(repo.currentSettings().businessType)
        val done = if (type == null) emptyList() else pending(repo, extras).filter { f ->
            runCatching { repo.applyLocal(Op.FitModulesToType(f.name, type.name, extras?.toList()), ACTOR, ACTOR) }.isSuccess
        }
        repo.metaPut(DONE, "1")
        return done
    }

    /** Quien aparece en la Actividad. */
    const val ACTOR = "Vitrina"

    /** Si la operación todavía tiene algo que apagar (se revisa al aplicarla, dentro de la transacción). */
    internal fun stillApplies(repo: Repository, op: Op.FitModulesToType): Feature? {
        val f = Feature.entries.firstOrNull { it.name == op.feature } ?: return null
        if (f !in BusinessFeatures.FIT) return null
        val s = repo.currentSettings()
        if (s.businessType != op.type) return null
        return f.takeIf { it in pending(repo, op.extras) }
    }

    /** Aplica [Op.FitModulesToType]: apaga el interruptor (no borra nada). */
    internal fun apply(repo: Repository, op: Op.FitModulesToType) {
        val f = stillApplies(repo, op) ?: return
        val key = BusinessFeatures.settingKey(f) ?: return
        repo.db.settingQueries.upsert(key, "false")
    }

    /** Lo que queda en la Actividad. */
    internal fun describe(repo: Repository, op: Op.FitModulesToType): Pair<String, String>? {
        val f = stillApplies(repo, op) ?: return null
        val type = BusinessType.of(op.type) ?: return null
        return "Se apagó ${f.title}: no corresponde a ${type.title.lowercase()}" to
            "Vitrina lo ajustó a tu tipo de negocio: no tenía datos de eso ni era un módulo extra. No se borró nada."
    }
}
