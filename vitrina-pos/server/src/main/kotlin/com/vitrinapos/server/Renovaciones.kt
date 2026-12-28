package com.vitrinapos.server

import com.vitrinapos.data.Payments
import com.vitrinapos.net.AutoRenewInfo
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Base64

/** Una fila de "Renovaciones automáticas" en el panel. [state]: programado, cobrado, fallo, sin_respuesta, cobrando, apagada, vencida, practica. */
@Serializable
data class AutoRow(
    val businessId: Long, val business: String, val plan: String, val months: Int, val card: String, val at: Long?, val amount: Long,
    val state: String, val reason: String = "",
)

/** Sección "Renovaciones automáticas" del panel → Cobros. */
@Serializable
data class AutoAdmin(
    val on: Boolean, val practice: Boolean, val withCard: Int, val businesses: Int, val weekCount: Int, val weekAmount: Long,
    val failed: Int, val paidMonth: Long, val rows: List<AutoRow> = emptyList(),
    /** Claves del API de Azul puestas (sin ellas, las tarjetas de Azul no se cobran solas: se manda el aviso con enlace). */
    val azulApi: Boolean = false,
)

/**
 * Renovación automática del plan (Cobros 2 · Parte A).
 *
 * Al pagar el plan, el dueño puede dejar marcada "Guardar la tarjeta y renovar sola". La pasarela (Azul DataVault o PayPal)
 * guarda la tarjeta y nos da una clave (token): aquí solo se guarda esa clave, CIFRADA con la llave maestra del servidor, con
 * la marca, los últimos 4 y el vencimiento. El número de la tarjeta nunca pasa por Vitrina POS.
 *
 * Cada día (tarea de la noche y al arrancar):
 *  - 3 días antes del vencimiento: correo "En 3 días se renueva tu plan" (o "tu tarjeta está vencida", si lo está).
 *  - El día que vence: se cobra el plan con la clave. Si pasa, el plan se extiende como con cualquier pago y llega el recibo.
 *  - Si no pasa: correo con el motivo; se intenta otra vez a los 2 y a los 4 días (el plan sigue en sus días de gracia).
 *    Después de 3 intentos se apaga la renovación de esa tarjeta y vuelven los avisos normales de vencimiento.
 *
 * Nunca se cobra dos veces el mismo período: cada intento se aparta en la base (negocio + vencimiento + intento) ANTES de
 * hablar con el banco. Si el banco no responde, ese intento queda "sin respuesta" y se le PREGUNTA al banco cómo quedó
 * (Azul: VerifyPayment por número de orden; PayPal: el mismo PayPal-Request-Id o el número del pedido); no se intenta otro
 * cobro hasta saber que el anterior no se cobró.
 */
class AutoRenew(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("renovaciones")
    private val control get() = s.control
    private val billing get() = s.billing

    companion object {
        const val SETTING = "cobro.auto"
        /** Días después del vencimiento en que se intenta cobrar: el mismo día, a los 2 y a los 4. */
        val RETRY_DAYS = listOf(0, 2, 4)
        /** Intentos que el panel puede sumar con "Reintentar" después de los automáticos. */
        const val MAX_ATTEMPTS = 9
        // Avisos ya enviados (tabla aviso_cobro, columna dias): los de vencimiento usan 7, 3, 1 y 0.
        const val NOTICE_SOON = 103
        const val NOTICE_EXPIRED = 104

        /** El texto que acepta el dueño al marcar la casilla (se guarda tal cual con la fecha y su IP). */
        fun consentText(months: Int) = "Guardar la tarjeta y renovar sola cada ${if (months == 12) "año" else "mes"}. " +
            "Te avisamos 3 días antes de cada cobro. Puedes quitarla cuando quieras en Mi plan."
        fun consentTextPaypal(months: Int) = "Guardar mi cuenta de PayPal y renovar solo cada ${if (months == 12) "año" else "mes"}. " +
            "Te avisamos 3 días antes de cada cobro. Puedes quitarla cuando quieras en Mi plan."

        /**
         * Tarjetas de la práctica (no son tarjetas reales: solo eligen qué simular).
         * La primera se aprueba siempre; la segunda se guarda bien pero al renovar sale "fondos insuficientes"; la tercera queda vencida.
         */
        val PRACTICE_CARDS = listOf("4111" to "Visa ••4111 · se aprueba siempre", "9995" to "Visa ••9995 · fondos insuficientes al renovar",
            "0069" to "Visa ••0069 · tarjeta vencida")
        fun practiceVault(last4: String): VaultCard {
            val l = last4.filter { it.isDigit() }.takeLast(4).takeIf { it.length == 4 && it in PRACTICE_CARDS.map { c -> c.first } } ?: "4111"
            return VaultCard("PRUEBA-" + Secure.code(12) + "-" + l, "Visa", l, if (l == "0069") "202401" else "203012")
        }

        fun methodOf(provider: String) = when (provider) { Payments.AZUL -> "tarjeta-azul"; Payments.PAYPAL -> "paypal"; else -> "practica" }
        fun label(brand: String, last4: String) = if (brand == "PayPal") "PayPal" + (if (last4.isNotBlank()) " $last4" else "") else "$brand ••$last4"
        private fun localDay(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(Tenants.ZONE).toLocalDate()
        private fun dayMs(d: LocalDate, like: Long): Long =
            Instant.ofEpochMilli(like).atZone(Tenants.ZONE).with(d).toInstant().toEpochMilli()
    }

    fun on(): Boolean = control.setting(SETTING) != "0"
    fun setOn(on: Boolean) = control.setSetting(SETTING, if (on) "1" else "0")

    private fun env(k: String) = billing.env(k)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Claves del API de Azul para cobrar con la tarjeta guardada (las pone vitrina-cobros azul): Auth1, Auth2 y el certificado
     * de cliente (.p12 con su contraseña). Sin ellas no se cobra solo con Azul: el dueño recibe el aviso con el enlace de pago.
     */
    fun azulApiKeys(): PayEngine.AzulApiKeys? {
        val store = env("AZUL_MERCHANT_ID") ?: return null
        val a1 = env("AZUL_AUTH1") ?: return null
        val a2 = env("AZUL_AUTH2") ?: return null
        val cert = env("AZUL_CERT") ?: return null
        if (!File(cert).canRead()) { log.warn("No se puede leer el certificado de Azul ({}): la renovación con Azul no se intenta", cert); return null }
        return PayEngine.AzulApiKeys(store, a1, a2, env("AZUL_CANAL") ?: "EC", env("AZUL_ENV").equals("REAL", true), cert, env("AZUL_CERT_CLAVE").orEmpty())
    }

    /** ¿Se puede cobrar solo con ese proveedor ahora? */
    fun ready(provider: String): Boolean = when (provider) {
        Payments.AZUL -> azulApiKeys() != null
        Payments.PAYPAL -> billing.paypalKeysOrNull() != null && billing.rate() > 0
        Payments.PRACTICE -> billing.practiceOn()
        else -> false
    }

    // ---------- La tarjeta guardada ----------

    private fun seal(token: String) = Base64.getEncoder().encodeToString(ServerPlatform.seal(s.config.masterKey, token.toByteArray()))
    /** La clave de la tarjeta, descifrada (solo para mandarla a la pasarela). */
    fun token(c: SavedCard): String = String(ServerPlatform.open(s.config.masterKey, Base64.getDecoder().decode(c.sealedToken)))

    fun label(c: SavedCard) = label(c.brand, c.last4)

    /** ¿La tarjeta ya no sirve en [at]? (por la fecha guardada: vale hasta el último día de su mes). */
    fun expiredAt(c: SavedCard, at: Long): Boolean {
        if (c.expires.length != 6) return false
        val ym = runCatching { YearMonth.of(c.expires.take(4).toInt(), c.expires.drop(4).toInt()) }.getOrNull() ?: return false
        return localDay(at).isAfter(ym.atEndOfMonth())
    }

    /** Guarda la tarjeta de un pago en el que el dueño dejó marcada la casilla (con su consentimiento: texto, fecha e IP). */
    fun saveFromPayment(paymentId: Long, o: PayOutcome) {
        val v = o.vault ?: return
        val p = control.payment(paymentId) ?: return
        val (ip, text) = control.paymentSave(p.id) ?: return
        val provider = when (p.method) { "tarjeta-azul" -> Payments.AZUL; "paypal" -> Payments.PAYPAL; "practica" -> Payments.PRACTICE; else -> return }
        store(p.businessId, provider, v, if (p.months == 12) 12 else 1, ip, text)
    }

    /** Guarda (o cambia) la tarjeta de un negocio. La anterior se borra también en la pasarela. */
    fun store(business: Long, provider: String, v: VaultCard, months: Int, ip: String, text: String, now: Long = System.currentTimeMillis()) {
        val old = control.savedCard(business)
        control.saveCard(SavedCard(business, provider, seal(v.token), v.brand, v.last4, v.expires, months, true, "", text, ip, now))
        if (old != null && runCatching { token(old) }.getOrNull() != v.token) forget(old)
        log.info("Tarjeta guardada para renovar: negocio {} · {}", business, label(v.brand, v.last4))
    }

    /** "Quitar tarjeta": se borra su clave aquí y, si se puede, también en la pasarela. */
    fun remove(business: Long) {
        val c = control.savedCard(business) ?: throw ApiError(HttpStatusCode.NotFound, "No hay tarjeta guardada")
        control.deleteCard(business)
        forget(c)
        log.info("Tarjeta quitada: negocio {}", business)
    }

    /**
     * Borra la clave en la pasarela (Azul DataVault DELETE / PayPal vault). Si falla, no importa: aquí ya no existe.
     * Va en la fila de fondo: quien quitó o cambió la tarjeta no espera al banco.
     */
    private fun forget(c: SavedCard) {
        val t = runCatching { token(c) }.getOrNull() ?: return
        s.background.run("borrar-tarjeta-plan") {
            runCatching {
                when (c.provider) {
                    Payments.AZUL -> azulApiKeys()?.let { s.pay.azulDeleteToken(it, t) }
                    Payments.PAYPAL -> billing.paypalKeysOrNull()?.let { s.pay.paypalDeleteVault(it, t) }
                    else -> Unit
                }
            }.onFailure { log.warn("No se pudo borrar la tarjeta en la pasarela: {}", it.message) }
        }
    }

    /** El dueño enciende o apaga la renovación en Mi plan. */
    fun switch(business: Long, on: Boolean, now: Long = System.currentTimeMillis()) {
        val c = control.savedCard(business) ?: throw ApiError(HttpStatusCode.NotFound, "No hay tarjeta guardada")
        if (on && expiredAt(c, now)) throw ApiError(HttpStatusCode.Conflict, "Tu tarjeta está vencida: toca Cambiar tarjeta")
        control.setCardActive(business, on, if (on) "" else "La apagaste en Mi plan")
    }

    private fun until(business: Long): Long? = control.subscription(business)?.let { maxOf(it.paidUntil ?: 0, it.trialUntil ?: 0) }?.takeIf { it > 0 }

    /**
     * ¿La renovación automática se encarga de este vencimiento? Entonces no se mandan los avisos normales ("tu plan vence…"):
     * ya llegan el de 3 días antes y, si falla, el del cobro.
     */
    fun covers(business: Long, until: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (!on()) return false
        val c = control.savedCard(business)?.takeIf { it.active } ?: return false
        if (expiredAt(c, until) || !ready(c.provider)) return false
        return localDay(until).plusDays(RETRY_DAYS.last() + 1L) >= localDay(now)
    }

    /** Lo que ve el dueño en Mi plan. */
    fun info(business: Long, now: Long = System.currentTimeMillis()): AutoRenewInfo? {
        val c = control.savedCard(business) ?: return null
        val until = until(business)
        val tries = until?.let { control.autoCharges(business, it) }.orEmpty()
        val last = tries.lastOrNull()
        val failed = last?.takeIf { it.state == "fallo" }
        val retry = failed?.takeIf { c.active && it.attempt < RETRY_DAYS.size && until != null }?.let { dayMs(localDay(until!!).plusDays(RETRY_DAYS[it.attempt].toLong()), until) }
        val exp = if (c.expires.length == 6) c.expires.drop(4) + "/" + c.expires.substring(2, 4) else ""
        return AutoRenewInfo(
            on = c.active && on(), brand = c.brand, last4 = c.last4, expires = exp, expired = expiredAt(c, until ?: now),
            provider = Payments.providerName(c.provider), months = c.months, nextAt = until?.takeIf { c.active },
            nextAmount = runCatching { s.planChanges.renewalAmount(business, c.months) }.getOrDefault(0),
            failed = failed?.reason.orEmpty(), retryAt = retry, graceUntil = until?.let { it + billing.graceDays() * 86_400_000L },
            offNote = when {
                !c.active -> c.reason
                !on() -> "Vitrina POS pausó los cobros automáticos: te avisamos por correo antes de que venza para que pagues."
                else -> ""
            },
            practice = c.provider == Payments.PRACTICE,
        )
    }

    // ---------- Cobro ----------

    /**
     * La revisión de cada día (y al arrancar): avisos de 3 días antes y cobros que tocan. Primero se aclaran los intentos
     * que quedaron sin respuesta. Con el interruptor del panel apagado no se cobra nada (quedan los avisos normales).
     * Devuelve cuántos cobros se aprobaron.
     */
    @Synchronized
    fun run(now: Long = System.currentTimeMillis()): Int {
        resolveUnsure(now)
        if (!on()) return 0
        var ok = 0
        for (c in control.savedCards().filter { it.active }) {
            runCatching { if (handle(c, now)) ok++ }.onFailure { log.error("Falló la renovación del negocio {}", c.businessId, it) }
        }
        if (ok > 0) log.info("Renovaciones cobradas: {}", ok)
        return ok
    }

    private fun handle(c: SavedCard, now: Long): Boolean {
        val biz = control.business(c.businessId) ?: return false
        // Suspendido por falta de pago sí se cobra (el pago lo reactiva); por otra razón, no.
        if (!Suspension.mayCharge(biz)) return false
        val until = until(c.businessId) ?: return false
        val left = ChronoUnit.DAYS.between(localDay(now), localDay(until))
        if (left > 3) return false
        val expired = expiredAt(c, until)
        if (left >= 1) {
            if (expired) noticeExpired(c, until) else if (ready(c.provider)) noticeSoon(c, until, left.toInt())
            return false
        }
        val late = -left
        if (late > RETRY_DAYS.last() + 1 || !ready(c.provider)) return false
        if (expired) {
            control.setCardActive(c.businessId, false, "La tarjeta está vencida")
            noticeExpired(c, until)
            return false
        }
        val tries = control.autoCharges(c.businessId, until)
        if (tries.any { it.state != "fallo" }) return false
        val n = tries.size
        if (n >= RETRY_DAYS.size || late < RETRY_DAYS[n]) return false
        return charge(c, until, n + 1, now) == "cobrado"
    }

    /**
     * Un intento de cobro: se aparta (negocio + vencimiento + intento) y se crea el pago ANTES de llamar al banco.
     * Devuelve cómo quedó: cobrado, practica, fallo, sin_respuesta; o null si otro ya tenía ese intento.
     */
    private fun charge(c: SavedCard, until: Long, attempt: Int, now: Long): String? {
        val biz = c.businessId
        val months = c.months
        // Una bajada de plan programada para este día entra antes del cobro: se cobra el precio del plan nuevo.
        s.planChanges.applyDue(now, biz)
        val amount = billing.amount(biz, months)
        if (amount <= 0) return null
        val usd = if (c.provider == Payments.PAYPAL) billing.usd(amount).takeIf { it > 0 } ?: return null else 0
        // Si el banco está cortado (no contesta), no se aparta un intento en balde: se prueba en la próxima vuelta.
        when (c.provider) {
            Payments.AZUL -> azulApiKeys()?.let { s.pay.ensureUp(Payments.AZUL, it.real) }
            Payments.PAYPAL -> billing.paypalKeysOrNull()?.let { s.pay.ensureUp(Payments.PAYPAL, it.live) }
        }
        val order = s.pay.newOrder()
        val id = control.claimAutoCharge(biz, until, attempt, order, c.provider, label(c), amount, months) ?: return null
        val pid = control.addOnlinePayment(biz, control.subscription(biz)?.planId.orEmpty(), months, amount, methodOf(c.provider), order, usd)
        control.markPaymentAuto(pid)
        control.setAutoPayment(id, pid)
        log.info("Cobro automático: negocio {} · {} · intento {} · orden {}", biz, Billing.money(amount), attempt, order)
        val o = runCatching { send(c, id, order, amount, usd, biz) }.onFailure { log.warn("El cobro automático {} no tuvo respuesta: {}", order, it.message) }.getOrNull()
        val done = finish(control.autoCharge(id)!!, o, now)
        // Sin respuesta: se pregunta enseguida cómo quedó (sin cobrar otra vez). Si tampoco se sabe, lo vuelve a preguntar la revisión de fondo.
        return if (done == "sin_respuesta") resolveOne(control.autoCharge(id)!!, now) else done
    }

    private fun describe(business: Long) = "Plan de Vitrina POS · " + (control.business(business)?.name ?: "")

    /** Habla con la pasarela. null = no se sabe si se cobró. */
    private fun send(c: SavedCard, id: Long, order: String, amount: Long, usd: Long, business: Long): PayOutcome? {
        return when (c.provider) {
            Payments.AZUL -> s.pay.azulSaleToken(azulApiKeys() ?: return null, token(c), order, amount)
            Payments.PAYPAL -> s.pay.paypalChargeVault(billing.paypalKeysOrNull() ?: return null, token(c), order, usd, describe(business))
                ?.let { (o, pedido) -> if (pedido.isNotBlank()) control.setAutoPaypalOrder(id, pedido); o }
            else -> practiceCharge(c)
        }
    }

    /** Práctica: la tarjeta ••9995 sale "fondos insuficientes"; las demás se aprueban. Nada se cobra. */
    private fun practiceCharge(c: SavedCard): PayOutcome =
        if (c.last4 == "9995") PayOutcome(Payments.DECLINED, card = label(c), message = PayEngine.declineText("51", "") + " (práctica)")
        else PayOutcome(Payments.APPROVED, "PR" + Secure.digits(4), label(c), "PRACTICA")

    /** Anota lo que dijo el banco de un intento. Un intento solo se cierra una vez (aunque dos revisiones lleguen a la vez). */
    private fun finish(a: AutoCharge, o: PayOutcome?, now: Long): String {
        val open = setOf("enviando", "sin_respuesta")
        val pid = a.paymentId
        val unsure = o == null || !o.verified || (o.status == Payments.PENDING && a.provider != Payments.PAYPAL)
        if (unsure) {
            control.setAutoState(a.id, "sin_respuesta", o?.message?.ifBlank { null } ?: "El banco no respondió: se le pregunta antes de volver a cobrar", open)
            return "sin_respuesta"
        }
        o!!
        if (o.status == Payments.APPROVED) {
            if (a.provider == Payments.PRACTICE) {
                if (!control.setAutoState(a.id, "practica", "Práctica: no se cobró y el plan no cambió", open)) return "practica"
                pid?.let { control.onlinePractice(it, o.card, o.ref) }
                ownerEmail(a.businessId)?.let { to ->
                    s.mail.send(to, "Vitrina POS · Renovación de práctica", "Era una prueba de la renovación automática: no se cobró nada a tu ${a.card} y tu plan no cambió.")
                }
                return "practica"
            }
            if (pid != null && control.onlineApproved(pid, o.card.ifBlank { a.card }, o.ref.ifBlank { o.authCode }))
                billing.approve(pid, "Cobro automático" + (if (o.authCode.isNotBlank()) " · autorización ${o.authCode}" else ""))
            // El banco dice que se cobró: vale aunque antes se hubiera dado por fallido (una respuesta que llegó tarde).
            control.setAutoState(a.id, "cobrado", "", open + "fallo")
            return "cobrado"
        }
        // No se cobró (el banco lo negó, o confirmó que no lo tiene).
        val reason = o.message.ifBlank { "El banco no aprobó el pago" }
        pid?.let { control.onlineFailed(it, reason) }
        if (!control.setAutoState(a.id, "fallo", reason, open)) return "fallo"
        afterFailure(a, reason)
        return "fallo"
    }

    /** Después de un cobro que no pasó: correo con el motivo y los próximos intentos; al tercero se apaga la renovación. */
    private fun afterFailure(a: AutoCharge, reason: String) {
        val due = localDay(a.until)
        val grace = a.until + billing.graceDays() * 86_400_000L
        val next = RETRY_DAYS.drop(a.attempt).map { dayMs(due.plusDays(it.toLong()), a.until) }
        val last = a.attempt >= RETRY_DAYS.size
        if (last) control.setCardActive(a.businessId, false, "No se pudo cobrar ${RETRY_DAYS.size} veces: $reason")
        val to = ownerEmail(a.businessId) ?: return
        val what = reason.replaceFirstChar { it.lowercase() }
        val body = buildString {
            append("El banco respondió: $what.\n")
            if (next.isNotEmpty()) append("Lo intentamos otra vez el ${next.joinToString(" y el ") { Billing.dayMonth(it) }}. ")
            else if (last) append("Apagamos la renovación automática de tu ${a.card}: no la volvemos a cobrar hasta que la cambies en Mi plan. ")
            append("Tu plan sigue funcionando hasta el ${Billing.dayMonth(grace)}.\n\n")
            append("Puedes pagar ahora con otra tarjeta, PayPal o transferencia: abre Vitrina POS → Mi plan → Pagar ahora.\n")
            append("Tarjeta: ${a.card} · Monto: ${Billing.money(a.amount)}")
        }
        s.mail.send(to, "Vitrina POS · No pudimos cobrar tu plan", body)
    }

    /** Correo de 3 días antes (una sola vez por vencimiento). */
    private fun noticeSoon(c: SavedCard, until: Long, left: Int) {
        if (control.reminderSent(c.businessId, until, NOTICE_SOON)) return
        val to = ownerEmail(c.businessId) ?: return
        val amount = runCatching { s.planChanges.renewalAmount(c.businessId, c.months) }.getOrDefault(0)
        val subject = "En $left ${if (left == 1) "día" else "días"} se renueva tu plan"
        val body = "El ${Billing.dayMonth(until)} cobraremos ${Billing.money(amount)} a tu ${label(c)} " +
            "(plan ${control.subscription(c.businessId)?.let { it.scheduledPlan ?: it.planId }?.let { control.plan(it)?.name ?: it }.orEmpty()} · ${if (c.months == 12) "1 año" else "1 mes"}).\n" +
            "Si quieres cambiar algo, entra a Vitrina POS → Mi plan: ahí puedes cambiar o quitar la tarjeta, o apagar la renovación." +
            (if (c.provider == Payments.PRACTICE) "\n\n(Modo práctica: no se cobra nada.)" else "")
        if (s.mail.send(to, "Vitrina POS · $subject", body)) control.markReminder(c.businessId, until, NOTICE_SOON)
    }

    /** La tarjeta guardada está vencida: no se intenta cobrar; se le pide cambiarla (una vez por vencimiento). */
    private fun noticeExpired(c: SavedCard, until: Long) {
        if (control.reminderSent(c.businessId, until, NOTICE_EXPIRED)) return
        val to = ownerEmail(c.businessId) ?: return
        val body = "Tu ${label(c)} guardada para renovar el plan está vencida, así que no la vamos a cobrar.\n" +
            "Cámbiala en Vitrina POS → Mi plan → Cambiar tarjeta, o paga con otra forma antes del ${Billing.dayMonth(until)}."
        if (s.mail.send(to, "Vitrina POS · Tu tarjeta guardada está vencida", body)) control.markReminder(c.businessId, until, NOTICE_EXPIRED)
    }

    /**
     * Intentos que quedaron sin respuesta (o cortados a la mitad hace más de 10 minutos): se le pregunta al banco cómo quedaron.
     * Si se cobró, se aplica; si el banco confirma que no, cuenta como fallido y sigue el calendario de reintentos.
     * Si todavía no se sabe, se deja como está: NUNCA se cobra otra vez mientras tanto.
     */
    fun resolveUnsure(now: Long = System.currentTimeMillis()): Int {
        var n = 0
        for (a in control.autoChargesUnsure(now - 10 * 60_000L)) if (resolveOne(a, now) != "sin_respuesta") n++
        return n
    }

    private fun resolveOne(a: AutoCharge, now: Long): String {
        val o = runCatching { statusOf(a, now) }.getOrNull() ?: return "sin_respuesta"
        return finish(a, if (o.status == Payments.EXPIRED) o.copy(status = Payments.DECLINED, message = "El banco no recibió el cobro") else o, now)
    }

    /** Pregunta a la pasarela por un intento, sin cobrar nada nuevo. null = no se pudo saber. */
    private fun statusOf(a: AutoCharge, now: Long): PayOutcome? { return when (a.provider) {
        Payments.AZUL -> azulApiKeys()?.let { s.pay.azulVerify(it, a.order, a.amount) }
        Payments.PAYPAL -> {
            val keys = billing.paypalKeysOrNull() ?: return null
            val usd = a.paymentId?.let { control.payment(it)?.usd } ?: return null
            when {
                a.paypalOrder.isNotBlank() -> s.pay.paypalOrder(keys, a.paypalOrder, usd)?.let { if (it.status == Payments.PENDING) it.copy(status = Payments.DECLINED) else it }
                // Sin número de pedido: se repite con el MISMO PayPal-Request-Id (PayPal devuelve el mismo pedido, no cobra otra vez; lo guarda 6 horas).
                now - a.at < 5 * 3_600_000L -> control.savedCard(a.businessId)?.let { c ->
                    s.pay.paypalChargeVault(keys, token(c), a.order, usd, describe(a.businessId))?.let { (o, pedido) -> if (pedido.isNotBlank()) control.setAutoPaypalOrder(a.id, pedido); o }
                }
                else -> null
            }
        }
        // La práctica no habla con nadie: lo que se cortó a la mitad, no se cobró.
        else -> PayOutcome(Payments.EXPIRED)
    } }

    // ---------- Panel ----------

    fun admin(now: Long = System.currentTimeMillis()): AutoAdmin {
        val monthStart = Instant.ofEpochMilli(now).atZone(Tenants.ZONE).withDayOfMonth(1).toLocalDate().atStartOfDay(Tenants.ZONE).toInstant().toEpochMilli()
        val cards = control.savedCards()
        val rows = cards.mapNotNull { c -> runCatching { row(c, now) }.getOrNull() }
        val weekEnd = localDay(now).plusDays(7)
        val week = rows.filter { it.state == "programado" && it.at != null && !localDay(it.at).isAfter(weekEnd) }
        return AutoAdmin(on(), billing.practiceOn(), cards.count { it.active }, control.allBusinesses().size, week.size, week.sumOf { it.amount },
            rows.count { it.state == "fallo" || it.state == "sin_respuesta" }, control.autoPaidSince(monthStart),
            rows.sortedWith(compareBy({ order(it.state) }, { it.at ?: Long.MAX_VALUE })), azulApiKeys() != null)
    }

    private fun order(state: String) = listOf("fallo", "sin_respuesta", "cobrando", "programado", "vencida", "apagada", "cobrado", "practica").indexOf(state).let { if (it < 0) 99 else it }

    private fun row(c: SavedCard, now: Long): AutoRow {
        val b = control.business(c.businessId)!!
        val sub = control.subscription(c.businessId)
        val plan = (sub?.planId?.let { control.plan(it)?.name ?: it } ?: "") + if (c.months == 12) " anual" else " mensual"
        val until = until(c.businessId)
        val amount = runCatching { billing.amount(c.businessId, c.months) }.getOrDefault(0)
        val last = control.lastAutoCharge(c.businessId)
        fun r(state: String, at: Long?, amt: Long = amount, reason: String = "") = AutoRow(c.businessId, b.name, plan, c.months, label(c), at, amt, state, reason)
        // Lo del vencimiento actual: fallo, sin respuesta o cobrando.
        if (last != null && last.until == until) when (last.state) {
            "fallo" -> return r("fallo", last.at, last.amount, last.reason)
            "sin_respuesta" -> return r("sin_respuesta", last.at, last.amount, last.reason)
            "enviando" -> return r("cobrando", last.at, last.amount)
            "practica" -> return r("practica", last.at, last.amount)
        }
        // Cobrado hace poco (el plan ya se extendió).
        if (last != null && last.state in setOf("cobrado", "practica") && now - last.updated < 7 * 86_400_000L) return r(last.state, last.updated, last.amount)
        if (!c.active) return r("apagada", until, reason = c.reason)
        if (until != null && expiredAt(c, until)) return r("vencida", until, reason = "Tarjeta vencida")
        return r("programado", until)
    }

    /** El panel pide intentar otra vez ahora (después de un fallo). Devuelve cómo quedó. */
    fun retry(business: Long, now: Long = System.currentTimeMillis()): String {
        val c = control.savedCard(business) ?: throw ApiError(HttpStatusCode.NotFound, "Ese negocio no tiene tarjeta guardada")
        val until = until(business) ?: throw ApiError(HttpStatusCode.Conflict, "Ese negocio no tiene plan")
        if (ChronoUnit.DAYS.between(localDay(now), localDay(until)) > 1) throw ApiError(HttpStatusCode.Conflict, "Todavía no le toca: se cobra el ${Billing.dayMonth(until)}")
        if (expiredAt(c, now)) throw ApiError(HttpStatusCode.Conflict, "La tarjeta está vencida: mándale el enlace para pagar")
        if (!ready(c.provider)) throw ApiError(HttpStatusCode.Conflict, "Faltan las claves de ${Payments.providerName(c.provider)} para cobrar solo (vitrina-cobros)")
        // Sin candado alrededor del banco (antes esperaba toda la renovación de la noche): dos intentos a la vez no pueden
        // cobrar el mismo período, porque la base aparta cada intento una sola vez (claimAutoCharge).
        val tries = control.autoCharges(business, until)
        if (tries.any { it.state != "fallo" }) throw ApiError(HttpStatusCode.Conflict, "Ese período ya se cobró o el banco todavía no responde")
        if (tries.size >= MAX_ATTEMPTS) throw ApiError(HttpStatusCode.Conflict, "Ya se intentó muchas veces: mándale el enlace para pagar")
        if (!c.active) control.setCardActive(business, true, "")
        return charge(control.savedCard(business)!!, until, tries.size + 1, now) ?: throw ApiError(HttpStatusCode.Conflict, "No se pudo intentar ahora")
    }

    /** El panel manda al dueño un correo con el enlace para pagar su plan. */
    fun sendLink(business: Long, origin: String): String {
        val to = ownerEmail(business) ?: throw ApiError(HttpStatusCode.Conflict, "Ese negocio no tiene correo")
        val months = control.savedCard(business)?.months ?: 1
        val method = billing.methods().firstOrNull { it == "tarjeta" || it == "paypal" }
            ?: throw ApiError(HttpStatusCode.Conflict, "No hay pago en línea encendido (tarjeta o PayPal)")
        val start = billing.startOnline(business, months, method, origin)
        val amount = control.payment(start.paymentId)?.amount ?: 0
        val ok = s.mail.send(to, "Vitrina POS · Enlace para pagar tu plan",
            "Aquí tienes el enlace para pagar tu plan de Vitrina POS (${Billing.money(amount)} · ${Billing.months(months)}):\n${start.url}\n\n" +
                "Ahí puedes pagar con otra tarjeta y dejarla guardada para que se renueve sola. También puedes pagar con PayPal o transferencia desde la app → Mi plan.")
        if (!ok) throw ApiError(HttpStatusCode.BadGateway, "No se pudo enviar el correo")
        return to
    }

    private fun ownerEmail(business: Long): String? = control.business(business)?.let { control.account(it.accountId)?.email }
}
