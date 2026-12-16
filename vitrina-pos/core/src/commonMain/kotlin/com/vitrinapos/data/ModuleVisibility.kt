package com.vitrinapos.data

/**
 * Las filas de Configuración → Módulos, con la clave del módulo en el plan ([PlanModules]).
 */
enum class ModuleRow(val planKey: String) {
    TALLER(PlanModules.WORKSHOP),
    SPA(PlanModules.SPA),
    CARWASH(PlanModules.CARWASH),
    PHARMA(PlanModules.PHARMA),
    INSURANCE(PlanModules.INSURANCE),
    IMEI(PlanModules.IMEI),
    VARIANTS(PlanModules.VARIANTS),
    QUOTES(PlanModules.QUOTES),
    LABELS(PlanModules.LABELS),
}

/**
 * Qué módulos ve el dueño en Configuración → Módulos (1.90): solo lo de su negocio. Un colmado no ve el taller, el
 * lavadero, los masajes, la farmacia, los seguros, el IMEI, las variantes ni las cotizaciones.
 *
 * Una fila sale si:
 *  - el tipo de negocio la trae;
 *  - está encendida (lo que se usa nunca se esconde);
 *  - se la activaron desde el panel como módulo extra ([extras]: lo que la nube suma al plan del negocio);
 *  - el tipo es Otro o no se ha elegido (entonces salen todas, el dueño escoge).
 *
 * Los módulos que trae el plan general (Esencial, Negocio, Pro) no cuentan: esos planes traen cotizaciones, variantes,
 * taller, IMEI y báscula para cualquier tipo de negocio, y con ellos el colmado volvería a ver lo de una tienda de celulares.
 */
object ModuleVisibility {
    /** Si el tipo de negocio trae ese módulo. */
    fun typeHas(type: BusinessType, m: ModuleRow): Boolean = when (m) {
        ModuleRow.TALLER -> type.taller
        ModuleRow.SPA -> type.spa
        ModuleRow.CARWASH -> type.carwash
        ModuleRow.PHARMA -> type.pharma
        ModuleRow.INSURANCE -> type.insurance
        ModuleRow.IMEI -> type.imei
        ModuleRow.VARIANTS -> type.variants
        ModuleRow.QUOTES -> type.quotes
        ModuleRow.LABELS -> type.labels
    }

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
    fun shown(s: AppSettings, m: ModuleRow, extras: Collection<String>? = null): Boolean {
        val type = BusinessType.of(s.businessType)
        if (type == null || type == BusinessType.OTHER) return true
        return typeHas(type, m) || isOn(s, m) || (extras != null && m.planKey in extras)
    }

    /**
     * La báscula (Configuración → Báscula de esta caja y Etiquetas de báscula, la tarjeta Báscula de Inventario): en los
     * negocios que pesan o que ya la usan ([BusinessType.scaleShown]) y, además, si el panel la activó como módulo extra
     * aunque el tipo de negocio no pese.
     */
    fun scaleShown(s: AppSettings, weighedProducts: Boolean, extras: Collection<String>? = null): Boolean =
        BusinessType.scaleShown(s, weighedProducts) || (extras != null && PlanModules.SCALE in extras)
}
