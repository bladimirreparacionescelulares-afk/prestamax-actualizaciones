package com.vitrinapos

/** Versión de la app. build.gradle.kts la lee de aquí: es el único lugar donde se cambia. */
object AppInfo {
    const val VERSION = "1.102.1"
    const val BUILD = 134
}

/** Funciones listas en el código pero todavía sin aprobar: no se ven hasta encenderlas aquí. */
object Features {
    /** Centro de masajes: se enciende cuando el dueño apruebe sus pantallas. */
    const val SPA = true
    /** Lavadero de vehículos: aparece al elegir el tipo de negocio cuando su Etapa 1 esté lista. */
    const val CARWASH = true
}
