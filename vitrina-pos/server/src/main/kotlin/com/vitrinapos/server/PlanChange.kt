package com.vitrinapos.server

import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.PaymentInfo
import com.vitrinapos.net.PlanChangeRequest
import com.vitrinapos.net.PlanChangeResult
import com.vitrinapos.net.PlanChangeView
import com.vitrinapos.net.PlanOffer
import com.vitrinapos.net.PlanQuote
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import org.slf4j.LoggerFactory
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Cambiar de plan (maqueta aprobada, frame D), con las reglas que aprobó el dueño:
 *
 * - **Subir** (el plan nuevo cuesta más al mes): empieza hoy. Lo que le quedaba pagado del plan de antes se descuenta del
 *   precio por días (precio mensual de antes / 30 × días que quedan, en centavos, hacia abajo). Si eso vale más que el precio,
 *   lo que sobra son días de más del plan nuevo. Queda pagado hasta hoy + los meses elegidos (+ esos días).
 *   Tarjeta o PayPal: cambia al aprobarse el pago; transferencia: cuando el panel aprueba el comprobante ([Billing.approve]).
 * - **Bajar**: no se pierde lo pagado. Sigue con su plan hasta "pagado hasta" y el nuevo empieza ese día, sin pagar nada hoy
 *   (queda programado y se puede cancelar). Se avisa antes de los equipos, usuarios o sucursales que tendrá que quitar.
 *   Vencido (sin días que queden), bajar es igual que subir: empieza hoy y se paga.
 * - **Prueba gratis**: cambia hoy, sin pagar; la prueba sigue con su misma fecha.
 * - **Mismo plan**: es "Pagar el plan" de siempre ([Billing.startOnline] / [Billing.transfer]).
 *
 * Al cambiar, los módulos del negocio son los del plan nuevo (salen del plan: [VitrinaServer.entitlements]) y los que trae
 * el plan nuevo se encienden en la app como al crear el negocio. Lo que ya tenga anotado no se borra.
 *
 * Todo recibe el id del negocio: lo usan la app (rutas /v1/cobro/… en [cambioPlanApi]) y la página "Mi cuenta".
 * Quién puede (el dueño o un administrador) lo revisa quien llama.
 */
class PlanChanges(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("cobros")
    private val control get() = s.control
    private val billing get() = s.billing

    companion object {
        const val UP = "subir"
        const val DOWN = "bajar"
        const val TRIAL = "prueba"
        const val SAME = "mismo"
        val PERIODS = listOf(1, 3, 12)
        /** El día en República Dominicana (las fechas del plan se cuentan por días de aquí). */
        fun localDay(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(Tenants.ZONE).toLocalDate()
        /** [ms] + [months] meses + [days] días, por el calendario de República Dominicana. */
        fun plus(ms: Long, months: Int, days: Int = 0): Long =
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(ms), Tenants.ZONE).plusMonths(months.toLong()).plusDays(days.toLong()).toInstant().toEpochMilli()
    }

    // ---------- Lo que puede elegir ----------

    /**
     * Los planes a los que puede cambiar: los que se ofrecen y tienen precio, de su tipo de negocio. Si su tipo no tiene
     * ninguno (el panel los ocultó), los generales, como al crear la cuenta. En el orden del panel (Básico, el del medio, Pro).
     */
    fun offers(business: Long): List<PlanInfo> {
        val biz = control.business(business) ?: throw ApiError(HttpStatusCode.NotFound, "El negocio no existe")
        val priced = control.plans().filter { it.public && it.monthly > 0 }
        val kind = PlanKinds.of(biz.type)
        return priced.filter { it.kind == kind }.ifEmpty { priced.filter { it.kind == PlanKinds.GENERAL } }
    }

    /** La pantalla "Cambiar de plan": su plan, los de su tipo (con el suyo aunque ya no se ofrezca), cada cotización y cómo pagar. */
    fun view(business: Long, now: Long = System.currentTimeMillis()): PlanChangeView {
        val e = s.entitlements(business)
        val current = control.subscription(business)?.planId?.let { control.plan(it) }
        val list = offers(business).let { o -> if (current != null && o.none { it.id == current.id }) listOf(current) + o else o }
        val quotes = list.flatMap { p -> PERIODS.mapNotNull { m -> runCatching { quote(business, p.id, m, now) }.getOrNull() } }
        val b = billing.view(business)
        val biz = control.business(business)
        return PlanChangeView(
            e.plan, e.planName, e.state, e.until,
            // Lo que trae cada plan: solo lo que le corresponde a su tipo de negocio (la regla única).
            list.map { PlanOffer(it.id, it.name, it.description, it.monthly, it.yearly, it.maxDevices, it.maxUsers, it.maxBranches,
                com.vitrinapos.data.BusinessFeatures.planIncludes(com.vitrinapos.data.BusinessType.of(biz?.type.orEmpty()), it.modules - Modules.retired),
                current = it.id == current?.id, recommended = it.recommended) },
            quotes, e.scheduledPlan, e.scheduledPlanName, e.scheduledFrom,
            b.methods, b.accounts, b.rate, b.cardBy, b.autoAvailable,
            blocked = if (biz != null && biz.suspended && biz.suspendedReason != Suspension.PAY) "Este negocio fue suspendido por Vitrina POS. Escríbenos para saber cómo reactivarlo." else "",
        )
    }

    // ---------- La cotización ----------

    /** Qué pasa si cambia a [planId] por [months] meses: precio, lo que le quedaba, lo que paga hoy, desde y hasta cuándo, y avisos. */
    fun quote(business: Long, planId: String, months: Int, now: Long = System.currentTimeMillis()): PlanQuote {
        if (months !in PERIODS) throw ApiError(HttpStatusCode.BadRequest, "Elige 1, 3 o 12 meses")
        val biz = control.business(business) ?: throw ApiError(HttpStatusCode.NotFound, "El negocio no existe")
        val sub = control.subscription(business) ?: throw ApiError(HttpStatusCode.NotFound, "El negocio no tiene plan")
        val current = control.plan(sub.planId)
        val target = control.plan(planId)?.takeIf { it.id == sub.planId || offers(business).any { o -> o.id == it.id } }
            ?: throw ApiError(HttpStatusCode.BadRequest, "Ese plan no está disponible para tu negocio")
        val state = Rules.state(sub, biz.suspended, now, billing.graceDays())
        val paidUntil = sub.paidUntil ?: 0
        // Días que le quedan pagados (por días de calendario, como "Quedan N días"); 0 si ya venció o vence hoy.
        val days = if (paidUntil > now) ChronoUnit.DAYS.between(localDay(now), localDay(paidUntil)).toInt().coerceAtLeast(0) else 0
        val price = billing.amount(business, months, target.id)
        val warnings = limitWarnings(business, target)
        return when {
            target.id == sub.planId -> {
                val amount = billing.amount(business, months)
                PlanQuote(target.id, target.name, months, SAME, amount, toPay = amount, usd = billing.usd(amount), from = now, until = billing.newUntil(business, months, now))
            }
            state == PlanState.TRIAL ->
                PlanQuote(target.id, target.name, months, TRIAL, price, toPay = 0, from = now, until = sub.trialUntil, warnings = warnings)
            days >= 1 && current != null && target.monthly < current.monthly ->
                PlanQuote(target.id, target.name, months, DOWN, price, toPay = 0, from = paidUntil, until = null, warnings = warnings)
            else -> {
                if (price <= 0) throw ApiError(HttpStatusCode.BadRequest, "Ese plan no tiene precio: escríbenos")
                // Lo que valía lo que le quedaba: lo que pagaba al mes (plan y extras) / 30 × días que quedan, hacia abajo.
                val oldMonthly = if (days > 0 && current != null) billing.amount(business, 1) else 0
                val credit = oldMonthly * days / 30
                val toPay = (price - credit).coerceAtLeast(0)
                // Si sobra, se vuelve días del plan nuevo (a su precio por día, hacia abajo).
                val newMonthly = billing.amount(business, 1, target.id)
                val extra = if (credit > price && newMonthly > 0) ((credit - price) * 30 / newMonthly).toInt() else 0
                PlanQuote(target.id, target.name, months, UP, price, credit, if (credit > 0) days else 0, current?.name.orEmpty(), toPay, billing.usd(toPay),
                    from = now, until = plus(now, months, extra), extraDays = extra, warnings = warnings)
            }
        }
    }

    /** "Tu plan nuevo permite 1 equipo y tienes 3: tendrás que quitar 2 (Más → Equipos)." Nada se quita solo. */
    fun limitWarnings(business: Long, target: PlanInfo): List<String> {
        val out = mutableListOf<String>()
        val devices = control.activeDeviceCount(business)
        if (target.maxDevices in 1 until devices) out += "${target.name} permite ${count(target.maxDevices, "equipo", "equipos")} y tienes $devices: " +
            "tendrás que quitar ${devices - target.maxDevices} en Más → Equipos."
        if (s.tenants.exists(business)) runCatching {
            val repo = s.tenants.repo(business)
            val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList()).size
            if (target.maxUsers in 1 until users) out += "${target.name} permite ${count(target.maxUsers, "usuario", "usuarios")} y tienes $users: " +
                "tendrás que desactivar ${users - target.maxUsers} en Configuración → Usuarios."
            val branches = repo.db.branchQueries.selectAll().executeAsList().count { it.active == 1L && it.warehouse == 0L }
            if (target.maxBranches in 1 until branches) out += "${target.name} permite ${count(target.maxBranches, "sucursal", "sucursales")} y tienes $branches: " +
                "tendrás que cerrar ${branches - target.maxBranches}."
        }.onFailure { log.warn("No se pudo contar usuarios y sucursales del negocio {}: {}", business, it.message) }
        return out
    }

    private fun count(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

    // ---------- Cambiar ----------

    /**
     * Cambia a [planId] según la cotización: en la prueba, ya; al bajar, lo programa; al subir, si lo que le quedaba alcanza,
     * ya; si no, empieza el pago con [method] ("tarjeta" o "paypal": devuelve la página del banco; "transferencia": manda el
     * comprobante [image]). Un negocio suspendido por otra razón no puede (como al pagar).
     */
    @Synchronized
    fun change(business: Long, planId: String, months: Int, method: String, origin: String, reference: String = "", image: ByteArray? = null,
               now: Long = System.currentTimeMillis()): PlanChangeResult {
        Suspension.checkCanPay(control, business)
        val q = quote(business, planId, months, now)
        return when (q.kind) {
            SAME -> pay(business, q, method, origin, reference, image, change = false)
            TRIAL -> {
                applyNow(business, q.plan, null, "en la prueba gratis")
                PlanChangeResult(true, "Listo: ya tienes el plan ${q.planName}." + (q.until?.let { " Tu prueba sigue hasta el ${Billing.dayMonth(it)}." } ?: ""),
                    entitlements = s.entitlements(business))
            }
            DOWN -> {
                schedule(business, q.plan)
                PlanChangeResult(true, "Listo: el ${Billing.dayMonth(q.from)} cambias al plan ${q.planName}, sin pagar nada hoy.", entitlements = s.entitlements(business))
            }
            else -> if (q.toPay <= 0) {
                applyNow(business, q.plan, q.until, "con lo que le quedaba del plan de antes")
                PlanChangeResult(true, "Listo: ya tienes el plan ${q.planName}, pagado hasta el ${Billing.dayMonth(q.until!!)}. No pagaste nada: alcanzó lo que te quedaba.",
                    entitlements = s.entitlements(business))
            } else pay(business, q, method, origin, reference, image, change = true)
        }
    }

    /** Empieza el pago como "Pagar el plan" (el mismo camino de Billing), con la cotización si es un cambio. */
    private fun pay(business: Long, q: PlanQuote, method: String, origin: String, reference: String, image: ByteArray?, change: Boolean): PlanChangeResult {
        val c = q.takeIf { change }
        return when (method) {
            "transferencia" -> PlanChangeResult(message = "Comprobante enviado: te avisamos al aprobarlo",
                payment = billing.transfer(business, q.months, reference, image ?: ByteArray(0), c))
            "tarjeta", "paypal" -> billing.startOnline(business, q.months, method, origin, c).let { PlanChangeResult(url = it.url, paymentId = it.paymentId) }
            else -> throw ApiError(HttpStatusCode.BadRequest, "Elige cómo vas a pagar")
        }
    }

    /** Cambia el plan ya (y, si se da, hasta cuándo queda pagado). Una bajada programada se olvida. */
    private fun applyNow(business: Long, planId: String, until: Long?, why: String) {
        val before = s.entitlements(business).modules
        control.tx { c ->
            c.u("UPDATE suscripcion SET plan_id = ?, plan_programado = NULL WHERE negocio_id = ?", planId, business)
            if (until != null) c.u("UPDATE suscripcion SET pagado_hasta = ? WHERE negocio_id = ?", Timestamp(until), business)
        }
        control.planTouched(business)
        afterChange(business, planId, before, why)
    }

    /** Programa la bajada: el plan nuevo empieza el día que termina lo pagado. */
    private fun schedule(business: Long, planId: String) {
        control.tx { c -> c.u("UPDATE suscripcion SET plan_programado = ?, programado_en = now() WHERE negocio_id = ?", planId, business) }
        control.planTouched(business)
        control.adminLog("Programó un cambio de plan", "negocio $business → $planId (cuando termine lo pagado)")
    }

    /** Cancela la bajada programada ("Cancelar" en Mi plan). Devuelve el plan como queda. */
    fun cancelScheduled(business: Long): Entitlements {
        val n = control.tx { c -> c.u("UPDATE suscripcion SET plan_programado = NULL WHERE negocio_id = ? AND plan_programado IS NOT NULL", business) }
        if (n == 0) throw ApiError(HttpStatusCode.NotFound, "No hay un cambio de plan programado")
        control.planTouched(business)
        control.adminLog("Canceló el cambio de plan programado", "negocio $business")
        return s.entitlements(business)
    }

    // ---------- Al aprobarse el pago ----------

    /** Anota en el pago que es un cambio de plan: a qué plan, los días de más y el descuento (para aprobarlo y para el panel). */
    internal fun markPayment(paymentId: Long, q: PlanQuote) {
        control.tx { c -> c.u("UPDATE pago SET plan_cambio = ?, dias_extra = ?, credito = ? WHERE id = ?", q.plan, q.extraDays, q.credit, paymentId) }
    }

    /**
     * Para [Billing.approve]: si [p] es de un cambio de plan, el plan nuevo y hasta cuándo queda pagado (desde hoy: el día que
     * se aprueba, con los meses y los días de más). null = se aprueba como un pago normal: no es un cambio, el negocio ya
     * tiene ese plan (un segundo pago del mismo cambio: se suma al final, no se pierde) o ese plan ya no existe.
     */
    internal fun approvalOf(p: PaymentInfo, now: Long = System.currentTimeMillis()): Pair<String, Long>? {
        if (p.changeTo.isBlank()) return null
        val sub = control.subscription(p.businessId) ?: return null
        if (sub.planId == p.changeTo) return null
        if (control.plan(p.changeTo) == null) { log.warn("El pago {} era para cambiar al plan {}, que ya no existe: se suma al plan de ahora", p.id, p.changeTo); return null }
        val extra = control.tx { c -> c.q("SELECT dias_extra FROM pago WHERE id = ?", p.id) { it.getInt(1) }.firstOrNull() } ?: 0
        return p.changeTo to plus(now, p.months, extra)
    }

    /** Después de cambiar: enciende en la app los módulos que trae el plan nuevo (como al crear el negocio) y lo anota. */
    internal fun afterChange(business: Long, planId: String, before: List<String>, why: String) {
        val plan = control.plan(planId) ?: return
        for (m in listOf(Modules.SPA, Modules.CARWASH, Modules.PHARMA, Modules.INSURANCE)) if (m in plan.modules && m !in before) s.switchOnModule(business, m)
        control.adminLog("Cambió de plan (el cliente)", "negocio $business → ${plan.id} · $why")
        log.info("Negocio {} cambió al plan {} ({})", business, plan.id, why)
    }

    // ---------- La bajada programada, el día que toca ----------

    /**
     * Aplica las bajadas programadas cuyo día ya llegó (el día de "pagado hasta", en hora de RD). La corre la tarea de cada
     * noche (antes de las renovaciones) y cada cobro automático para su negocio ([only]). Cada una entra una sola vez:
     * el cambio solo se hace si el plan programado sigue siendo el mismo. Devuelve cuántas entraron.
     */
    fun applyDue(now: Long = System.currentTimeMillis(), only: Long? = null): Int {
        val rows: List<Triple<Long, String, Long?>> = if (only != null)
            listOfNotNull(control.subscription(only)?.let { sub -> sub.scheduledPlan?.let { Triple(only, it, sub.paidUntil) } })
        else control.tx { c ->
            c.q("SELECT negocio_id, plan_programado, pagado_hasta FROM suscripcion WHERE plan_programado IS NOT NULL ORDER BY negocio_id") {
                Triple(it.getLong(1), it.getString(2), it.getTimestamp(3)?.time)
            }
        }
        var done = 0
        for ((biz, planId, until) in rows) runCatching {
            if (until != null && localDay(until) > localDay(now)) return@runCatching
            if (control.plan(planId) == null) {
                control.tx { c -> c.u("UPDATE suscripcion SET plan_programado = NULL WHERE negocio_id = ? AND plan_programado = ?", biz, planId) }
                log.warn("El plan programado {} del negocio {} ya no existe: se quitó el cambio", planId, biz)
                return@runCatching
            }
            val before = s.entitlements(biz).modules
            val changed = control.tx { c -> c.u("UPDATE suscripcion SET plan_id = plan_programado, plan_programado = NULL WHERE negocio_id = ? AND plan_programado = ?", biz, planId) } == 1
            if (!changed) return@runCatching
            control.planTouched(biz)
            afterChange(biz, planId, before, "programado")
            done++
            val name = control.plan(planId)?.name ?: planId
            control.business(biz)?.let { b -> control.account(b.accountId)?.email }?.let { to ->
                s.mail.send(to, "Vitrina POS · Tu plan cambió a $name", "Desde hoy ${control.business(biz)?.name.orEmpty()} tiene el plan $name, como lo programaste en Mi plan.\n" +
                    "Lo que ya tenías anotado no se borra. Puedes cambiar de plan cuando quieras desde Vitrina POS → Mi plan.")
            }
        }.onFailure { log.error("No se pudo aplicar el cambio de plan programado del negocio {}", biz, it) }
        if (done > 0) log.info("Cambios de plan programados aplicados: {}", done)
        return done
    }

    /** Lo que se cobrará en la próxima renovación: con el plan programado, si hay uno (empieza justo ese día). */
    fun renewalAmount(business: Long, months: Int): Long =
        billing.amount(business, months, control.subscription(business)?.scheduledPlan?.takeIf { control.plan(it) != null })
}

/** Rutas de la app para cambiar de plan (bajo /v1). [manager]: el dueño o un administrador (devuelve el negocio). */
fun Route.cambioPlanApi(s: VitrinaServer, manager: (ApplicationCall) -> Long) {
    get("/cobro/planes") { call.respond(s.planChanges.view(manager(call))) }
    post("/cobro/cotizar") {
        val biz = manager(call)
        val r = call.receive<PlanChangeRequest>()
        call.respond(s.planChanges.quote(biz, r.plan, r.months))
    }
    post("/cobro/cambiar") {
        val biz = manager(call)
        if (call.request.header("Content-Length")?.toLongOrNull()?.let { it > 12L * 1024 * 1024 } == true) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 8 MB)")
        val r = call.receive<PlanChangeRequest>()
        val image = r.image.takeIf { it.isNotBlank() }?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrElse { throw ApiError(HttpStatusCode.BadRequest, "No se pudo leer la foto") } }
        call.respond(s.planChanges.change(biz, r.plan, r.months, r.method, call.siteOrigin(), r.reference, image))
    }
    post("/cobro/cambio/cancelar") { call.respond(s.planChanges.cancelScheduled(manager(call))) }
}
