package com.vitrinapos.data

/**
 * Las filas de Configuración → Módulos, con la clave del módulo en el plan ([PlanModules]).
 */
enum class ModuleRow(val planKey: String, val feature: Feature) {
    TALLER(PlanModules.WORKSHOP, Feature.TALLER),
    SPA(PlanModules.SPA, Feature.SPA),
    CARWASH(PlanModules.CARWASH, Feature.CARWASH),
    PHARMA(PlanModules.PHARMA, Feature.PHARMA),
    INSURANCE(PlanModules.INSURANCE, Feature.INSURANCE),
    IMEI(PlanModules.IMEI, Feature.IMEI),
    VARIANTS(PlanModules.VARIANTS, Feature.VARIANTS),
    QUOTES(PlanModules.QUOTES, Feature.QUOTES),
    LABELS(PlanModules.LABELS, Feature.LABELS),
}

/**
 * Qué módulos ve el dueño en Configuración → Módulos (1.90): solo lo de su negocio. Un colmado no ve el taller, el
 * lavadero, los masajes, la farmacia, los seguros, el IMEI, las variantes ni las cotizaciones.
 *
 * Una fila sale si se le ofrece ([BusinessFeatures.offered], la regla única):
 *  - el tipo de negocio la trae o la puede encender (la tabla aprobada; sin tipo elegido, todas);
 *  - se la activaron desde el panel como módulo extra ([extras]: lo que la nube suma al plan del negocio);
 *  - ya tiene datos de eso ([used]: un spa con órdenes de taller viejas la ve y la puede apagar).
 * Un interruptor que quedó encendido de otro tipo (cambió de tipo, configuración vieja) ya no la saca.
 *
 * Los módulos que trae el plan general (Esencial, Negocio, Pro) no cuentan: esos planes traen cotizaciones, variantes,
 * taller, IMEI y báscula para cualquier tipo de negocio, y con ellos el colmado volvería a ver lo de una tienda de celulares.
 */
object ModuleVisibility {
    /** Si el tipo de negocio trae ese módulo encendido. */
    fun typeHas(type: BusinessType, m: ModuleRow): Boolean = BusinessFeatures.typeOn(type, m.feature)

    /** Si está encendido en Configuración → Módulos. */
    fun isOn(s: AppSettings, m: ModuleRow): Boolean = when (m) {
        ModuleRow.TALLER -> s.modTaller
        ModuleRow.SPA -> s.modSpa
        ModuleRow.CARWASH -> s.modCarwash
        ModuleRow.PHARMA -> s.modPharma
        ModuleRow.INSURANCE -> s.modInsurance
        ModuleRow.IMEI -> s.modImei
        ModuleRow.VARIANTS -> s.modVariants
        ModuleRow.QUOTES -> s.modQuotes
        ModuleRow.LABELS -> s.modLabels
    }

    /** Si la fila sale en Configuración → Módulos. [extras]: los módulos extra que puso el panel (null = sin nube). */
    fun shown(s: AppSettings, m: ModuleRow, extras: Collection<String>? = null, used: Set<Feature> = emptySet()): Boolean =
        BusinessFeatures.offered(FeatureCtx(s, extras = extras, used = used), m.feature)

    /**
     * La báscula (Configuración → Báscula de esta caja y Etiquetas de báscula, la tarjeta Báscula de Inventario): en los
     * negocios que pesan o que ya la usan ([BusinessType.scaleShown]) y, además, si el panel la activó como módulo extra
     * aunque el tipo de negocio no pese.
     */
    fun scaleShown(s: AppSettings, weighedProducts: Boolean, extras: Collection<String>? = null): Boolean =
        BusinessType.scaleShown(s, weighedProducts) || (extras != null && PlanModules.SCALE in extras)
}
