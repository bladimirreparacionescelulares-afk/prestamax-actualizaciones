package com.vitrinapos.server

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Op
import com.vitrinapos.fiscal.TaxId
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable

/**
 * Panel → ficha del negocio → "Editar datos". Solo viene lo que cambió (lo que no viene, o viene null, no se toca).
 * - name, type: en la base central y en la configuración del negocio (le llega a sus equipos al sincronizar).
 * - ownerName, email: de la cuenta del dueño (valen para todos sus negocios; con el correo entra a la app).
 * - whatsapp: en la base central (el que dejó al registrarse).
 * - phone, rnc: en la configuración del negocio (los usa el ticket; el RNC también la facturación electrónica si la tiene).
 * - plan, removeExtras: al cambiar el tipo, el plan de su tipo y quitar los extras que solo eran del tipo de antes (en el mismo paso).
 */
@Serializable data class BusinessEdit(
    val name: String? = null, val type: String? = null, val ownerName: String? = null, val email: String? = null,
    val whatsapp: String? = null, val phone: String? = null, val rnc: String? = null,
    val plan: String? = null, val removeExtras: List<String>? = null,
)

@Serializable data class TypeChange(val type: String, val plan: String? = null, val removeExtras: List<String>? = null)

/**
 * Lo que se guardó. [planMismatch]: el plan que tiene no es de su nuevo tipo (p. ej. un plan de farmacia en un supermercado);
 * [planKind] es el tipo de plan que le toca (GENERAL, PHARMACY, CARWASH o SPA) para ofrecerle uno de esos.
 */
@Serializable data class BusinessEdited(
    val message: String, val changed: List<String> = emptyList(), val planMismatch: Boolean = false,
    val planKind: String = PlanKinds.GENERAL, val warning: String = "",
    /** El plan del mismo nivel en la familia de su tipo (Farmacia → Negocio, Farmacia Pro → Pro), si no tiene uno de su tipo. */
    val suggestedPlan: String? = null,
)

/**
 * Los módulos de la app según el tipo de negocio y el plan, igual que al crear la cuenta (VitrinaServer.seedBusiness):
 * lo que trae el tipo ([BusinessType.apply]) y, además, masajes, lavadero, farmacia y seguros si el plan los incluye.
 */
internal fun typedSettings(base: AppSettings, type: BusinessType?, plan: PlanInfo?): AppSettings {
    val typed = type?.apply(base) ?: base
    return typed.copy(
        modSpa = typed.modSpa || (plan != null && Modules.SPA in plan.modules),
        modCarwash = typed.modCarwash || (plan != null && Modules.CARWASH in plan.modules),
        modPharma = typed.modPharma || (plan != null && Modules.PHARMA in plan.modules),
        modInsurance = typed.modInsurance || (plan != null && Modules.INSURANCE in plan.modules),
    )
}

/**
 * El plan del mismo nivel en otra familia: básico → básico, el del medio → el del medio, pro → pro
 * (Farmacia Básica → Esencial, Farmacia → Negocio, Farmacia Pro → Pro). Se ordenan por precio los que se ofrecen
 * (con precio) de cada familia; si las familias no tienen la misma cantidad, se reparte en proporción.
 * Null si el plan ya es de esa familia o la familia no tiene planes que se ofrezcan.
 */
fun ControlStore.equivalentPlan(planId: String, kind: String): String? {
    val all = plans()
    val cur = all.firstOrNull { it.id == planId }
    if (cur != null && cur.kind == kind) return null
    fun ladder(k: String) = all.filter { it.kind == k && it.public && it.monthly > 0 }.sortedWith(compareBy({ it.monthly }, { it.id }))
    val target = ladder(kind).ifEmpty { all.filter { it.kind == kind }.sortedWith(compareBy({ it.monthly }, { it.id })) }
    if (target.isEmpty()) return null
    if (cur == null) return target.first().id
    val from = ladder(cur.kind)
    val rank = from.indexOfFirst { it.id == cur.id }.takeIf { it >= 0 } ?: from.count { it.monthly < cur.monthly }.coerceAtMost((from.size - 1).coerceAtLeast(0))
    val idx = if (from.size <= 1 || target.size == from.size) rank.coerceAtMost(target.size - 1)
        else Math.round(rank.toDouble() * (target.size - 1) / (from.size - 1)).toInt()
    return target[idx.coerceIn(0, target.size - 1)].id
}

/** Para la ficha del panel: el plan equivalente en cada familia (GENERAL, PHARMACY, CARWASH, SPA); en la suya, el que tiene. */
fun ControlStore.equivalentPlans(planId: String): Map<String, String> =
    (listOf(PlanKinds.GENERAL) + PlanKinds.SPECIAL).associateWith { k -> equivalentPlan(planId, k) ?: planId }

/** Cambia los datos del negocio desde el panel. Primero revisa todo; si algo está mal no se guarda nada. */
fun VitrinaServer.editBusiness(id: Long, r: BusinessEdit): BusinessEdited {
    val b = control.business(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese negocio no existe")
    val acc = control.account(b.accountId) ?: throw ApiError(HttpStatusCode.NotFound, "La cuenta del dueño no existe")
    fun bad(msg: String): Nothing = throw ApiError(HttpStatusCode.BadRequest, msg)
    val hasBase = tenants.exists(id)
    val st: AppSettings? = if (hasBase) tenants.use(id) { it.currentSettings() } else null
    fun needBase(what: String) { if (st == null) throw ApiError(HttpStatusCode.Conflict, "$what se guarda en la configuración del negocio, y este negocio todavía no la tiene") }

    // ---------- Revisar ----------
    val name = r.name?.trim()?.replace(Regex("\\s+"), " ")?.also { if (it.length !in 2..80) bad("El nombre lleva de 2 a 80 letras") }?.takeIf { it != b.name }

    val type = r.type?.trim()?.let { BusinessType.of(it) ?: bad("Ese tipo de negocio no existe") }
        ?.takeIf { it.name != b.type || (st != null && st.businessType != it.name) }

    // Plan nuevo (va con el cambio de tipo, o solo) y extras que se quitan: los que solo eran del tipo de antes.
    val curPlan = entitlements(id).plan
    val newPlan = r.plan?.trim()?.takeIf { it.isNotEmpty() && it != curPlan }?.let { control.plan(it) ?: bad("Ese plan no existe") }
    val extras = control.extraModules(id)
    val removeExtras = r.removeExtras.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct().onEach {
        if (it !in extras) bad("${Modules.label(it)} no es un extra de este negocio")
    }

    val ownerName = r.ownerName?.trim()?.replace(Regex("\\s+"), " ")?.also { if (it.length !in 2..80) bad("El nombre del dueño lleva de 2 a 80 letras") }?.takeIf { it != acc.name }

    val email = r.email?.trim()?.lowercase()?.takeIf { it != acc.email }?.also {
        if (!VitrinaServer.isEmail(it) || it.length > 120) bad("Escribe un correo válido")
        control.accountByEmail(it)?.let { other -> if (other.first.id != acc.id) throw ApiError(HttpStatusCode.Conflict, "Ese correo ya lo usa otra cuenta de Vitrina POS") }
    }

    val contacts = control.businessContacts()[id]
    val whatsapp = r.whatsapp?.trim()?.replace(Regex("\\s+"), " ")?.also {
        val d = it.count(Char::isDigit)
        if (it.isNotEmpty() && (d !in 10..15 || it.any { c -> !c.isDigit() && c !in " +-()." })) bad("Revisa el WhatsApp: lleva de 10 a 15 números")
    }?.takeIf { it != contacts?.first.orEmpty() }

    val phone = r.phone?.trim()?.replace(Regex("\\s+"), " ")?.also {
        val d = it.count(Char::isDigit)
        if (it.isNotEmpty() && (d !in 7..15 || it.length > 30 || it.any { c -> !c.isDigit() && c !in " +-()." })) bad("Revisa el teléfono: lleva de 7 a 15 números")
    }?.takeIf { it != st?.phone?.trim() }
    if (phone != null) needBase("El teléfono")

    // El RNC del negocio (el que sale en el ticket). Si ya tiene RNC en la facturación electrónica, también ese: es el mismo negocio.
    val rnc = r.rnc?.let(TaxId::digits)?.also { if (it.isNotEmpty() && it.length != 9 && it.length != 11) bad("El RNC lleva 9 números (o 11 si es una cédula)") }
        ?.takeIf { it != TaxId.digits(st?.taxId.orEmpty()) || (it.isNotEmpty() && st != null && st.fiscalRnc.isNotBlank() && it != TaxId.digits(st.fiscalRnc)) }
    if (rnc != null) needBase("El RNC")
    val fiscalRnc = rnc?.takeIf { it.isNotEmpty() && st != null && (st.fiscalRnc.isNotBlank() || st.fiscalEnabled) && it != TaxId.digits(st.fiscalRnc) }
    if (fiscalRnc != null) control.receptorBusiness(fiscalRnc)?.let { other ->
        if (other != id) throw ApiError(HttpStatusCode.Conflict, "Ese RNC ya está registrado en otro negocio de Vitrina POS (#$other)")
    }

    // ---------- Guardar ----------
    val changed = mutableListOf<String>()
    fun shown(v: String) = v.ifBlank { "—" }
    fun log(action: String, before: String, after: String) = control.adminLog(action, "negocio $id · «${shown(before)}» → «${shown(after)}»")

    if (email != null) {
        try { control.setAccountEmail(acc.id, email) } catch (e: java.sql.SQLException) {
            if (e.sqlState == "23505") throw ApiError(HttpStatusCode.Conflict, "Ese correo ya lo usa otra cuenta de Vitrina POS") else throw e
        }
        log("Cambió el correo del dueño", acc.email, email)
        // Aviso a los dos correos: el de antes (por si no lo pidió él) y el nuevo (para que sepa con cuál entra).
        val text = "Hola${if (acc.name.isBlank()) "" else " " + acc.name}:\n\nEl correo para entrar a Vitrina POS de ${b.name} cambió de ${acc.email} a $email.\n\n" +
            "Desde ahora entras a la app con $email y la misma contraseña. Tus equipos siguen funcionando como siempre.\n\n" +
            "Si no pediste este cambio, escríbenos enseguida."
        runCatching { mailer.send(acc.email, "Cambió el correo de tu cuenta de Vitrina POS", text) }
        runCatching { mailer.send(email, "Cambió el correo de tu cuenta de Vitrina POS", text) }
        changed += "Correo"
    }
    if (ownerName != null) { control.setAccountName(acc.id, ownerName); log("Cambió el nombre del dueño", acc.name, ownerName); changed += "Dueño" }
    if (whatsapp != null) { control.setBusinessWhatsapp(id, whatsapp); log("Cambió el WhatsApp", contacts?.first.orEmpty(), whatsapp); changed += "WhatsApp" }
    if (name != null) {
        control.renameBusiness(id, name)
        if (hasBase) tenants.use(id) { it.applyLocal(Op.SaveSettings(mapOf("businessName" to name)), "Administración", "Nube") }
        control.adminLog("Cambió el nombre de un negocio", "negocio $id · «${b.name}» → «$name»")
        changed += "Nombre"
    }
    if (newPlan != null) {
        val before = entitlements(id).modules
        control.setPlan(id, newPlan.id); control.adminLog("Cambió el plan", "negocio $id → ${newPlan.id}")
        // Igual que al cambiar el plan solo: pasar a uno con Centro de masajes lo enciende en la app (con el tipo, lo hace el tipo).
        if (type == null && Modules.SPA !in before && Modules.SPA in newPlan.modules) switchOnModule(id, Modules.SPA)
        changed += "Plan"
    }
    for (m in removeExtras) { control.removeExtraModule(id, m); control.adminLog("Quitó un módulo", "negocio $id · $m") }
    if (removeExtras.isNotEmpty()) changed += if (removeExtras.size == 1) "Extra quitado" else "Extras quitados"
    // Configuración del negocio: un solo cambio con todo lo que cambió (teléfono, RNC y tipo con sus módulos).
    if (hasBase && (phone != null || rnc != null || type != null)) tenants.use(id) { repo ->
        val cur = repo.currentSettings()
        var next = cur
        if (phone != null) next = next.copy(phone = phone)
        if (rnc != null) next = next.copy(taxId = TaxId.format(rnc))
        if (fiscalRnc != null) next = next.copy(fiscalRnc = fiscalRnc)
        // Como si se hubiera registrado con ese tipo y ese plan: el tipo, los módulos que trae y los que trae el plan.
        // Lo del tipo de antes (lotes de farmacia, turnos, sesiones) no se borra: la app lo esconde.
        if (type != null) next = typedSettings(next, type, control.plan(entitlements(id).plan))
        val before = cur.toMap()
        val diff = next.toMap().filter { (k, v) -> k !in AppSettings.LOCAL_KEYS && before[k] != v }
        if (diff.isNotEmpty()) repo.applyLocal(Op.SaveSettings(diff), "Administración", "Nube")
    }
    if (phone != null) { log("Cambió el teléfono", st?.phone.orEmpty(), phone); changed += "Teléfono" }
    if (rnc != null) {
        if (fiscalRnc != null) { control.setReceptor(fiscalRnc, id); fiscalPoke(id) }
        log("Cambió el RNC", TaxId.digits(st?.taxId.orEmpty()).let(TaxId::format), TaxId.format(rnc))
        changed += "RNC"
    }
    if (type != null) {
        control.setBusinessType(id, type.name)
        control.adminLog("Cambió el tipo de negocio", "negocio $id · «${BusinessType.of(b.type)?.title ?: shown(b.type)}» → «${type.title}»")
        changed += "Tipo"
    }
    var mismatch = false
    var warning = ""
    var suggested: String? = null
    val kind = PlanKinds.of(type?.name ?: b.type)
    val plan = control.plan(entitlements(id).plan)
    if (type != null && plan != null && plan.kind != kind) {
        mismatch = true
        suggested = control.equivalentPlan(plan.id, kind)
        warning = "El plan ${plan.name} es ${KIND_FOR[plan.kind] ?: "de otro tipo de negocio"} y ${type.title} usa ${KIND_PLANS[kind] ?: "otros planes"}. Cámbiale el plan para que tenga lo suyo."
    }
    if (rnc != null && fiscalRnc != null) warning = listOf(warning, "La facturación electrónica ahora usa el RNC ${TaxId.format(fiscalRnc)}.").filter { it.isNotBlank() }.joinToString(" ")
    // En el mismo orden que la ficha.
    val order = listOf("Nombre", "Tipo", "Plan", "Extra quitado", "Extras quitados", "Dueño", "Correo", "WhatsApp", "Teléfono", "RNC")
    changed.sortBy { order.indexOf(it) }
    val message = when {
        changed.isEmpty() -> "No había nada que cambiar"
        changed.size == 1 -> "${changed[0]} guardado"
        else -> "Guardado: " + changed.joinToString(", ")
    }
    return BusinessEdited(message, changed, mismatch, kind, warning, suggested)
}

/** "para farmacias": de qué tipo de negocio es un plan. */
private val KIND_FOR = mapOf("GENERAL" to "general", "PHARMACY" to "para farmacias", "CARWASH" to "para lavaderos", "SPA" to "para centros de masajes")
/** Los planes que le tocan a cada tipo. */
private val KIND_PLANS = mapOf("GENERAL" to "los planes generales", "PHARMACY" to "los planes de farmacia", "CARWASH" to "los planes de lavadero", "SPA" to "los planes de masajes")
