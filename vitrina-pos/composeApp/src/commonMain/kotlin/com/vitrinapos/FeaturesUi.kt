package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessFeatures
import com.vitrinapos.data.Feature
import com.vitrinapos.data.FeatureCtx
import com.vitrinapos.data.Roles
import com.vitrinapos.data.WhatsAppAuto

/**
 * La regla única de qué ve cada tipo de negocio ([BusinessFeatures], la tabla aprobada) para las pantallas: todas preguntan
 * aquí en vez de mirar `s.modTaller`, `s.modImei`, `planHas`… sueltos. Así un centro de masajes no ve en ninguna parte nada
 * del taller, los fiados, el IMEI o el lavadero, y un módulo comprado como extra trae lo suyo.
 *
 * - [sees]: lo ve (menús, botones, textos, permisos, roles).
 * - [offers]: se le ofrece (la fila en Módulos, su pantalla de ajustes, el candado de "Otras funciones").
 *
 * [s]: la configuración que se está mirando (en una pantalla, la que se lee con `app.settings`, para que se vuelva a dibujar al
 * cambiar). De qué tiene datos y si Fiados está encendido se siguen como estado ([AppState.usedNow], [AppState.fiadosOnNow]).
 */
fun AppState.featureCtx(s: AppSettings = settingsNow, f: Feature? = null): FeatureCtx =
    FeatureCtx(s, fiadosOn = fiadosOnNow, extras = planExtras(), plan = graph.cloud?.plan?.value?.modules, used = usedFor(f, s))

/** Lo ve este negocio. */
fun AppState.sees(f: Feature, s: AppSettings = settingsNow): Boolean = BusinessFeatures.shown(featureCtx(s, f), f)

/** Se le ofrece a este negocio (aunque esté apagado). */
fun AppState.offers(f: Feature, s: AppSettings = settingsNow): Boolean = BusinessFeatures.offered(featureCtx(s, f), f)

/** Las plantillas de WhatsApp automático que le aplican (vacío = la fila de Configuración no sale). */
fun AppState.waTemplates(s: AppSettings = settingsNow): List<WhatsAppAuto.Tpl> = WhatsAppAuto.applying(featureCtx(s))

/** "Acepta recibir avisos por WhatsApp" en la ficha del cliente: lo que recibe (null = no sale la casilla). */
fun AppState.waOptInText(s: AppSettings = settingsNow): String? = WhatsAppAuto.optInText(featureCtx(s))

/**
 * Los roles que se pueden elegir al crear o cambiar un usuario: Técnico solo con el taller, Mensajero solo con pedidos a
 * domicilio. [current]: el rol que ya tiene ese usuario (se sigue mostrando aunque su módulo ya no esté).
 */
fun AppState.rolesFor(s: AppSettings = settingsNow, current: String? = null): List<String> = Roles.all.filter { r ->
    r == current || when (r) {
        Roles.TECH -> sees(Feature.TALLER, s)
        Roles.COURIER -> sees(Feature.DELIVERY, s)
        else -> true
    }
}

/** De qué tiene datos, y para la báscula y la venta por medida, también los productos (solo si se pregunta por ellas). */
private fun AppState.usedFor(f: Feature?, s: AppSettings): Set<Feature> {
    val base = usedNow
    return when (f) {
        Feature.SCALE -> if (s.liveScaleOn || s.scaleOn || s.scaleIp.isNotBlank() ||
            repo.products.value.any { it.active == 1L && com.vitrinapos.data.Scale.isWeight(it.unit) }) base + Feature.SCALE else base
        Feature.MEASURE -> if (repo.products.value.any { it.active == 1L && com.vitrinapos.data.Units.isMeasure(it.unit) }) base + Feature.MEASURE else base
        else -> base
    }
}

/** Lo que puede hacer cada rol, con lo de su negocio (a un spa no se le dice que el vendedor cotiza ni prepara pedidos). */
fun AppState.roleDescription(r: String, s: AppSettings = settingsNow): String = when (r) {
    Roles.SELLER -> listOfNotNull("Vende", "cotiza".takeIf { sees(Feature.QUOTES, s) }, "atiende clientes", "prepara pedidos para la caja".takeIf { offers(Feature.ORDERS, s) }, "abre la caja")
        .let { it.dropLast(1).joinToString(", ") + " y " + it.last() } + ". No anula ventas ni cambia la configuración."
    Roles.CASHIER -> if (offers(Feature.ORDERS, s)) Roles.description(r) else "Cobra en la caja y abre y cierra la caja. No cambia la configuración."
    else -> Roles.description(r)
}

/** Si el permiso sale en la ficha del usuario: solo los de lo que el negocio ve (lo que ya tenía se guarda igual). */
fun AppState.permissionShown(p: com.vitrinapos.data.Permission, s: AppSettings = settingsNow): Boolean = when (p) {
    com.vitrinapos.data.Permission.WORKSHOP, com.vitrinapos.data.Permission.WORKSHOP_DELIVER -> sees(Feature.TALLER, s)
    com.vitrinapos.data.Permission.QUOTES -> sees(Feature.QUOTES, s)
    com.vitrinapos.data.Permission.LABELS -> sees(Feature.LABELS, s)
    // Venta al por mayor (85): solo si el negocio la encendió.
    com.vitrinapos.data.Permission.WHOLESALE -> sees(Feature.WHOLESALE, s)
    // Masajes (96): "Solo mi agenda", solo con masajes.
    com.vitrinapos.data.Permission.SPA_OWN -> sees(Feature.SPA, s)
    com.vitrinapos.data.Permission.FIADOS -> sees(Feature.FIADOS, s)
    com.vitrinapos.data.Permission.DELIVER -> sees(Feature.DELIVERY, s)
    com.vitrinapos.data.Permission.ORDER_PREPARE, com.vitrinapos.data.Permission.ORDER_CHARGE, com.vitrinapos.data.Permission.ORDER_DELIVER -> sees(Feature.ORDERS, s)
    com.vitrinapos.data.Permission.HR_LEAVE, com.vitrinapos.data.Permission.HR_PAY -> sees(Feature.HR, s)
    com.vitrinapos.data.Permission.BANKS -> sees(Feature.BANKS, s)
    else -> true
}

/** El detalle del permiso con lo de su negocio ("IMEI" solo con IMEI, "estados del taller" solo con el taller). */
fun AppState.permissionDetail(p: com.vitrinapos.data.Permission, s: AppSettings = settingsNow): String = when (p) {
    com.vitrinapos.data.Permission.ADJUST_STOCK -> if (sees(Feature.IMEI, s)) p.detail else "Ajustar existencias, conteo físico, mermas y kardex"
    com.vitrinapos.data.Permission.SETTINGS -> if (sees(Feature.TALLER, s)) p.detail else "Datos del negocio, impuestos, ticket y respaldo"
    com.vitrinapos.data.Permission.DELETE_RECORDS -> if (sees(Feature.QUOTES, s)) p.detail else "Borrar productos, clientes y proveedores"
    else -> p.detail
}

/**
 * Los negocios que ya existen (ver [com.vitrinapos.data.TypeFit]): una sola vez se apaga lo que quedó encendido de otro tipo
 * sin datos ni extra, y se anota en la Actividad. En un negocio sin nube lo hace solo el equipo que guarda los datos (el que
 * trabaja solo o el principal de la red del local); uno conectado al principal o a la nube nunca (en la nube lo hace la nube).
 */
suspend fun AppState.fitTypeOnce() {
    if (graph.client != null || graph.cloud != null) return
    val role = repo.role
    if (role == com.vitrinapos.data.NetRole.CLIENT || role == com.vitrinapos.data.NetRole.CLOUD) return
    runCatching { kotlinx.coroutines.withContext(platform.io) { com.vitrinapos.data.TypeFit.run(repo, null) } }
}
