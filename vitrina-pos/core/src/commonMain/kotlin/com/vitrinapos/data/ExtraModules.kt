package com.vitrinapos.data

/**
 * Los módulos del supermercado que se encienden o apagan según el tipo de negocio (Configuración → Módulos):
 * pedidos a domicilio, envases retornables, promociones, puntos para clientes y recetas. Recibir mercancía con el escáner
 * y los reportes nuevos no se apagan: están en todos los negocios que compran y venden.
 */
enum class ExtraModule(val feature: Feature) { DELIVERY(Feature.DELIVERY), ENVASES(Feature.ENVASES), PROMOS(Feature.PROMOS), LOYALTY(Feature.LOYALTY), RECIPES(Feature.RECIPES) }

/**
 * Qué trae cada tipo de negocio, qué se puede encender y qué se ve: sale de la regla única ([BusinessFeatures], la tabla
 * aprobada). Por ejemplo, las recetas solo en colmado (para encender), supermercado (encendidas) y Otro; las promociones en
 * todos menos masajes y lavadero; los puntos en todos.
 *
 * Lo que se usa nunca se esconde: con envases creados, promociones o recetas, se ven aunque el módulo esté apagado
 * (y la fila sale en Módulos aunque el tipo no lo traiga).
 */
object ExtraModules {
    /** Los tipos de promoción que salen a la vista en el colmado, la ferretería y los demás; los otros van en "Más tipos". */
    val SIMPLE_PROMOS = listOf(Promotions.XY, Promotions.COMBO, Promotions.CATEGORY)
    val MORE_PROMOS = Promotions.kinds - SIMPLE_PROMOS.toSet()

    /**
     * El valor de un módulo que nunca se guardó. Sin tipo de negocio: encendido (como las instalaciones de antes, con todo).
     * Si el tipo ya se eligió con estos módulos ([AppSettings.extraModsSet]): lo que trae el tipo. Si no (un negocio que ya
     * trabajaba antes de que existieran): apagado, salvo los envases del colmado y el supermercado (no cambian nada hasta que
     * se crea un envase). Los pedidos a domicilio no pasan por aquí: sin guardar quedan apagados.
     */
    fun missingDefault(businessType: String?, m: ExtraModule, typeChosen: Boolean): Boolean {
        val t = BusinessType.of(businessType.orEmpty()) ?: return true
        return when (m) {
            ExtraModule.ENVASES -> t.envases
            ExtraModule.PROMOS -> typeChosen && t.promos
            ExtraModule.RECIPES -> typeChosen && t.recipes
            ExtraModule.DELIVERY -> false
            ExtraModule.LOYALTY -> false
        }
    }

    /** Si el tipo de negocio lo trae encendido (al crear el negocio o al elegir el tipo). */
    fun typeHas(t: BusinessType, m: ExtraModule): Boolean = BusinessFeatures.typeOn(t, m.feature)

    /** Si al tipo de negocio le aplica (si no, la fila no sale en Módulos salvo que ya se use). Sin tipo, todo. */
    fun applies(t: BusinessType?, m: ExtraModule): Boolean = BusinessFeatures.typeOffers(t, m.feature)

    /** Si está encendido en Configuración → Módulos (los puntos, en su propia pantalla). */
    fun isOn(s: AppSettings, m: ExtraModule): Boolean = when (m) {
        ExtraModule.DELIVERY -> s.modDelivery
        ExtraModule.ENVASES -> s.modEnvases
        ExtraModule.PROMOS -> s.modPromos
        ExtraModule.LOYALTY -> Loyalty.of(s).on
        ExtraModule.RECIPES -> s.modRecipes
    }

    /**
     * Si se ven sus botones y menús ([BusinessFeatures.shown]): le corresponde al tipo y está encendido, o ya se usa ([used]:
     * hay envases, promociones o recetas). Un interruptor que quedó encendido de otro tipo no lo saca.
     */
    fun shown(s: AppSettings, m: ExtraModule, used: Boolean = false): Boolean =
        BusinessFeatures.shown(FeatureCtx(s, used = if (used) setOf(m.feature) else emptySet()), m.feature)

    /** Si la fila sale en Configuración → Módulos: le aplica al tipo o ya se usa ([BusinessFeatures.offered]). */
    fun rowShown(s: AppSettings, m: ExtraModule, used: Boolean = false): Boolean =
        BusinessFeatures.offered(FeatureCtx(s, used = if (used) setOf(m.feature) else emptySet()), m.feature)

    /** Los 6 tipos de promoción a la vista: en el supermercado y sin tipo elegido. En los demás, 3 y "Más tipos". */
    fun allPromoKinds(s: AppSettings): Boolean {
        val t = BusinessType.of(s.businessType)
        return t == null || t == BusinessType.SUPER
    }

    /** Los tipos de promoción a la vista (el resto va en "Más tipos"). */
    fun visiblePromoKinds(s: AppSettings): List<String> = if (allPromoKinds(s)) Promotions.kinds else SIMPLE_PROMOS

    /** "Más tipos" empieza abierto si la promoción que se está cambiando (o la que viene escrita) es de los otros tipos. */
    fun morePromosOpen(s: AppSettings, kind: String?): Boolean = !allPromoKinds(s) && kind != null && kind in MORE_PROMOS
}
