package com.vitrinapos.server

import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.db.AutoCharge
import com.vitrinapos.db.AutoPay
import com.vitrinapos.db.Payment
import com.vitrinapos.net.AutoPayLinkMade
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import org.slf4j.LoggerFactory
import java.util.Base64

/**
 * Membresías que se cobran solas (Cobros 2 · Parte B), para el lavadero y el centro de masajes.
 *
 * El negocio le manda al cliente un enlace por WhatsApp. Ahí el cliente guarda su tarjeta en el banco del NEGOCIO (sus claves
 * de Azul o PayPal; nunca las de Vitrina POS): pagando la renovación ahora (Azul guarda la tarjeta con SaveToDataVault, PayPal
 * la cuenta al pagar) o solo guardándola sin cobrar (Azul, "Creación Token Datavault"). El banco nos da una clave (token):
 * se guarda CIFRADA en la base del negocio, fuera de las tablas que se copian a los equipos (a los equipos solo llegan la marca,
 * los últimos 4, el vencimiento y cómo va el cobro). También se guarda el consentimiento: el texto que vio, la fecha y su IP.
 *
 * Cada día (tarea de la noche y al arrancar), en cada negocio con el interruptor "Cobrar membresías solas" encendido:
 *  - El día que vence la membresía se cobra el precio de su plan con la clave. Si pasa, se registra la renovación como una
 *    pagada normal: la venta del plan (con su comprobante si el negocio factura), pagada con ese cobro en línea, la membresía
 *    extendida y la actividad. Al cliente le llega el recibo por correo, si tiene correo.
 *  - Si no pasa: se reintenta a los 2 y 4 días; la membresía sale en "Por renovar" con el motivo. Al tercer fallo se apaga.
 *  - Tarjeta vencida: no se intenta; sale en "Por renovar" con "Tarjeta vencida".
 *  - Cada intento que falla (y la tarjeta vencida) le llega al cliente por correo, si tiene correo: el motivo, cuándo se vuelve a
 *    intentar y el enlace para pagar o cambiar la tarjeta (el mismo del aviso por WhatsApp). Un solo correo por intento.
 *  - En práctica no se cobra nada: no hay venta, ni comprobante, ni dinero, y la membresía no se extiende (como la práctica del
 *    plan de Vitrina POS). La membresía dice "Cobro de práctica" para poder probar el camino completo.
 *
 * Nunca se cobra dos veces (el mismo esquema que la renovación del plan): el intento se aparta en la base (membresía +
 * vencimiento + intento) ANTES de hablar con el banco; si el banco no responde, se le pregunta cómo quedó (Azul VerifyPayment,
 * PayPal con el mismo PayPal-Request-Id o el número del pedido) y no se intenta otro cobro hasta saberlo.
 */
class MemberAutoPay(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("membresias")
    private val pay get() = s.pay
    private val reservas by lazy { Reservas(s) }
    private val json = Json { ignoreUnknownKeys = true }
    /** La página pública del enlace: pocas vueltas por minuto desde la misma dirección. */
    private val pageLimit = RateLimiter(30)
    private fun guard(ip: String) {
        if (ip.isNotBlank() && !pageLimit.allow("tarjeta-socio:$ip")) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
    }

    /** La clave de la tarjeta (cifrada en la base del negocio) con el consentimiento del cliente. */
    @Serializable data class Vault(val provider: String, val token: String, val consent: String, val ip: String, val at: Long)

    /** Lo que aceptó el cliente en la página antes de ir al banco (se usa cuando vuelve). [card]: tarjeta de prueba elegida (práctica). */
    @Serializable data class Consent(val text: String, val ip: String, val at: Long, val card: String = "")

    companion object {
        /** Negocios con membresías que se cobran solas (en la base central): la tarea de cada día solo abre esos. */
        const val REGISTRY = "membresias.auto"
        fun tokenKey(id: Long) = "autopay.tok.$id"
        fun consentKey(paymentId: Long) = "autopay.pago.$paymentId"
        fun saveKey(code: String) = "autopay.guardar.$code"
        /** Ya se le mandó al cliente el correo de este intento fallido (o de la tarjeta vencida de ese vencimiento). */
        fun failMailKey(chargeId: Long) = "autopay.aviso.$chargeId"
        fun expiredMailKey(id: Long, due: Long) = "autopay.aviso.vencida.$id.$due"
        /** Dirección de las páginas del negocio (la de sus enlaces), para armar el enlace del correo sin una petición a mano. */
        const val BASE_KEY = "autopay.base"
        private const val DAY = 86_400_000L
    }

    // ---------- La clave de la tarjeta (nunca sale de la nube) ----------

    fun vault(repo: Repository, id: Long): Vault? = runCatching {
        val raw = repo.metaGet(tokenKey(id))?.takeIf { it.isNotBlank() } ?: return null
        json.decodeFromString(Vault.serializer(), String(repo.platform.unprotect(Base64.getDecoder().decode(raw))))
    }.getOrNull()

    private fun putVault(repo: Repository, id: Long, v: Vault?) {
        repo.metaPut(tokenKey(id), if (v == null) "" else Base64.getEncoder().encodeToString(repo.platform.protect(json.encodeToString(Vault.serializer(), v).toByteArray())))
    }

    private fun <T> getMeta(repo: Repository, key: String, ser: kotlinx.serialization.KSerializer<T>): T? =
        repo.metaGet(key)?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(ser, it) }.getOrNull() }

    /** Guarda (o cambia) la tarjeta de una membresía. La anterior se borra también en el banco. */
    private fun store(repo: Repository, a: AutoPay, provider: String, v: VaultCard, c: Consent) {
        val old = vault(repo, a.id)
        putVault(repo, a.id, Vault(provider, v.token, c.text, c.ip, c.at))
        repo.applyLocal(Op.AutoPayCard(a.id, provider, v.brand, v.last4, v.expires, c.at), "Cliente", "Enlace de tarjeta", a.branchId)
        if (old != null && old.token != v.token) forget(repo, old)
        log.info("Tarjeta guardada para una membresía: {} · {}", a.id, Payments.cardLabel(v.brand, v.last4))
    }

    /**
     * Borra la clave en el banco (Azul DataVault DELETE / PayPal vault). Si falla, no importa: aquí ya no existe.
     * Va en la fila de fondo: quien quitó o cambió la tarjeta no espera al banco (las claves se leen antes, aquí).
     */
    private fun forget(repo: Repository, v: Vault) {
        val azul = if (v.provider == Payments.AZUL) runCatching { pay.azulApiKeysOf(repo) }.getOrNull() ?: return else null
        val paypal = if (v.provider == Payments.PAYPAL) runCatching { pay.paypalKeysOf(repo) }.getOrNull() ?: return else null
        if (azul == null && paypal == null) return
        s.background.run("borrar-tarjeta-membresia") {
            runCatching {
                azul?.let { pay.azulDeleteToken(it, v.token) }
                paypal?.let { pay.paypalDeleteVault(it, v.token) }
            }.onFailure { log.warn("No se pudo borrar la tarjeta en el banco: {}", it.message) }
        }
    }

    /** "Quitar tarjeta" desde la app: se borra aquí y en el banco, y se apaga el cobro automático. */
    fun remove(repo: Repository, id: Long, user: String, device: String, branch: Long) {
        repo.db.autoPayQueries.byId(id).executeAsOneOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "Esa membresía no tiene tarjeta guardada")
        val v = vault(repo, id)
        putVault(repo, id, null)
        repo.applyLocal(Op.AutoPayRemove(id, user), user, device, branch)
        v?.let { forget(repo, it) }
    }

    // ---------- Qué se puede usar en este negocio ----------

    /** ¿Ese proveedor puede cobrar solo ahora? (Azul con su API; PayPal con claves y tasa; la práctica encendida). */
    fun ready(repo: Repository, provider: String): Boolean {
        val st = repo.currentSettings()
        return when (provider) {
            Payments.AZUL -> pay.azulApiKeysOf(repo) != null
            Payments.PAYPAL -> pay.paypalKeysOf(repo) != null && st.payPaypalRate > 0
            Payments.PRACTICE -> st.payPractice
            else -> false
        }
    }

    private fun register(business: Long) = synchronized(this) {
        val ids = s.control.setting(REGISTRY).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
        if (business !in ids) s.control.setSetting(REGISTRY, (ids + business).sorted().joinToString(","))
    }

    // ---------- El enlace para guardar la tarjeta ----------

    /** La app pide el enlace para una membresía: se crea (o se renueva) y se devuelve su dirección para mandarla por WhatsApp. */
    fun createLink(business: Long, repo: Repository, kind: String, memberId: Long, user: String, device: String, branch: Long, host: String): AutoPayLinkMade {
        val st = repo.currentSettings()
        if (!st.payAutoMembers) throw ApiError(HttpStatusCode.Conflict, "Enciende «Cobrar membresías solas» en Más → Cobros en línea")
        if (Payments.autoProviders(st).none { ready(repo, it) })
            throw ApiError(HttpStatusCode.Conflict, "Para cobrar membresías solas conecta Azul (con su API) o PayPal en Más → Cobros en línea")
        val m = repo.autoMember(kind, memberId) ?: throw ApiError(HttpStatusCode.NotFound, "Esa membresía no existe")
        if (!m.live) throw ApiError(HttpStatusCode.Conflict, "Solo una membresía mensual activa se puede cobrar sola")
        // Si ya tiene un enlace abierto (por ejemplo, el del correo de un cobro que falló), se usa el mismo: así los dos sirven.
        val code = openCode(repo.db.autoPayQueries.byMember(kind, memberId).executeAsOneOrNull()) ?: reservas.newLinkCode(business)
        val id = repo.applyLocal(Op.AutoPayLink(kind, memberId, code, Payments.AUTO_LINK_DAYS, user), user, device, branch).let { (it as JsonPrimitive).longOrNull ?: it.toString().trim('"').toLong() }
        register(business)
        val base = reservas.baseUrl(host)
        if (repo.metaGet(BASE_KEY) != base) repo.metaPut(BASE_KEY, base)
        return AutoPayLinkMade(id, code, base + "/m/" + code)
    }

    /** El código del enlace si todavía está abierto (nadie lo usó y no venció). */
    private fun openCode(a: AutoPay?): String? = a?.linkCode?.takeIf { it.isNotBlank() && (a.linkExpiresAt ?: 0) > System.currentTimeMillis() }

    /**
     * El enlace para pagar o cambiar la tarjeta que va en el correo: el mismo que lleva el aviso por WhatsApp (se usa el abierto
     * o se crea uno, y vale [Payments.AUTO_LINK_DAYS] días). Vacío si no se puede armar (la membresía ya no está activa, o
     * todavía no se sabe la dirección de las páginas del negocio).
     */
    private fun retryLink(biz: Long, repo: Repository, a: AutoPay): String = runCatching {
        val base = repo.metaGet(BASE_KEY)?.takeIf { it.isNotBlank() } ?: s.config.bookingUrl.ifBlank { return@runCatching "" }
        val code = openCode(a) ?: reservas.newLinkCode(biz)
        repo.applyLocal(Op.AutoPayLink(a.kind, a.memberId, code, Payments.AUTO_LINK_DAYS, "Cobro automático"), "Cobro automático", "Nube", a.branchId)
        "$base/m/$code"
    }.getOrElse { log.warn("No se pudo armar el enlace de la membresía {}: {}", a.id, it.message); "" }

    /** El negocio y la membresía del enlace. [open] = que el enlace siga vigente. */
    private fun linkOf(code: String, open: Boolean = true): Triple<Long, Repository, AutoPay> {
        val clean = code.trim().uppercase()
        val biz = clean.substringBefore('-', "").toLongOrNull(36) ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace no existe")
        s.control.business(biz)?.takeIf { s.tenants.exists(biz) } ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace no existe")
        val repo = s.tenants.repo(biz)
        val a = repo.db.autoPayQueries.byLink(clean).executeAsOneOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace no existe")
        if (open && (a.linkExpiresAt ?: 0) < System.currentTimeMillis()) throw ApiError(HttpStatusCode.Gone, "Este enlace ya no está activo. Pídele otro al negocio por WhatsApp.")
        return Triple(biz, repo, a)
    }

    private fun bizName(biz: Long, repo: Repository) = repo.currentSettings().businessName.ifBlank { s.control.business(biz)?.name.orEmpty() }

    /** Lo que el cliente ve al abrir el enlace. */
    fun page(code: String, ip: String = ""): String {
        guard(ip)
        val (biz, repo, a) = runCatching { linkOf(code) }.getOrElse { return PayHtml.result(false, "Enlace no disponible", it.message ?: "Este enlace no existe") }
        val st = repo.currentSettings()
        val m = repo.autoMember(a.kind, a.memberId)?.takeIf { it.live } ?: return PayHtml.result(false, "Membresía no activa", "Esta membresía ya no está activa. Escríbele al negocio.")
        val amount = repo.autoAmount(a.kind, m.productId) ?: return PayHtml.result(false, "Plan no disponible", "El plan de esta membresía ya no existe. Escríbele al negocio.")
        val name = bizName(biz, repo)
        val card = Payments.autoCardProvider(st)?.takeIf { ready(repo, it) }
        val paypal = Payments.PAYPAL.takeIf { it in Payments.autoProviders(st) && ready(repo, it) }
        if (!st.payAutoMembers || (card == null && paypal == null)) return PayHtml.result(false, "No disponible ahora", "$name no está guardando tarjetas ahora. Escríbele por WhatsApp.")
        val sym = st.currencySymbol
        val next = if (m.paidUntil > System.currentTimeMillis()) "Pagada hasta el ${Time.longDate(m.paidUntil)}" else "Venció el ${Time.longDate(m.paidUntil)}"
        val current = if (a.brand.isNotBlank() || a.last4.isNotBlank()) "Ahora se cobra a tu ${Payments.cardLabel(a.brand, a.last4)}. La nueva la reemplaza." else ""
        return PayHtml.memberCard(name, m.planName, Money.format(amount, sym), m.clientName, next, Payments.autoConsent(name, m.planName, paypal != null),
            card?.let { "Pagar ${Money.format(amount, sym)} ahora" }, card != null,
            paypal?.let { "Pagar con PayPal (US$ ${pay.usdValue(Payments.usd(amount, st.payPaypalRate))})" }.orEmpty(),
            card == Payments.PRACTICE, current, "/v1/tarjeta-socio/${a.linkCode}/ir")
    }

    /** Respuesta de la página: HTML o una dirección a la que ir (PayPal). */
    class Page(val html: String? = null, val redirect: String? = null)

    /**
     * El cliente tocó un botón: [action] "pagar" (con tarjeta), "paypal" o "guardar" (sin cobrar). Con la casilla [save] marcada se
     * anota su consentimiento (texto que vio, fecha e IP) y se pide al banco guardar la tarjeta.
     */
    fun go(code: String, action: String, save: Boolean, origin: String, ip: String): Page {
        guard(ip)
        val (biz, repo, a) = runCatching { linkOf(code) }.getOrElse { return Page(PayHtml.result(false, "Enlace no disponible", it.message ?: "")) }
        val st = repo.currentSettings()
        val m = repo.autoMember(a.kind, a.memberId)?.takeIf { it.live } ?: return Page(PayHtml.result(false, "Membresía no activa", "Esta membresía ya no está activa."))
        val amount = repo.autoAmount(a.kind, m.productId) ?: return Page(PayHtml.result(false, "Plan no disponible", "El plan ya no existe."))
        val name = bizName(biz, repo)
        if (!st.payAutoMembers) return Page(PayHtml.result(false, "No disponible ahora", "$name no está guardando tarjetas ahora."))
        val now = System.currentTimeMillis()
        val card = Payments.autoCardProvider(st)?.takeIf { ready(repo, it) }
        val offersPaypal = Payments.PAYPAL in Payments.autoProviders(st) && ready(repo, Payments.PAYPAL)
        // Se guarda exactamente el texto que vio en la página.
        val consent = Consent(Payments.autoConsent(name, m.planName, offersPaypal), ip.take(60), now)
        if (action == "guardar") {
            if (!save) return Page(PayHtml.result(false, "No se guardó la tarjeta", "Para guardarla hay que marcar la casilla. Vuelve al enlace e inténtalo otra vez."))
            card ?: return Page(PayHtml.result(false, "No disponible", "Este negocio solo guarda la tarjeta al pagar."))
            repo.metaPut(saveKey(a.linkCode), json.encodeToString(Consent.serializer(), consent))
            val back = "$origin/v1/tarjeta-socio/${a.linkCode}/vuelta"
            return Page(when (card) {
                Payments.AZUL -> {
                    val c = pay.creds(repo, Payments.AZUL) ?: return Page(PayHtml.result(false, "No disponible", "El negocio no tiene Azul listo."))
                    PayHtml.redirect("Azul", PayEngine.azulTokenPage(c.env), PayEngine.azulTokenForm(c, "$back/aprobado", "$back/rechazado", "$back/cancelado"))
                }
                else -> PayHtml.practiceFor(name, "Guardar tu tarjeta · hoy no se cobra nada", Money.format(0, st.currencySymbol), "$back/practica", cards = AutoRenew.PRACTICE_CARDS)
            })
        }
        val paypal = action == "paypal"
        val provider = if (paypal) Payments.PAYPAL.takeIf { offersPaypal } else card
        provider ?: return Page(PayHtml.result(false, "No disponible", "Ese medio de pago no está disponible ahora."))
        // Si alguien ya está pagando esta renovación (otra pestaña), no se abre otro cobro enseguida.
        val recent = repo.db.paymentQueries.byAutoPay(a.id, 5).executeAsList().filter { it.kind == Payments.RENEWAL && now - it.createdAt < 10 * 60_000L }
        if (recent.any { it.status == Payments.APPROVED && it.provider != Payments.PRACTICE }) return Page(PayHtml.result(true, "Ya está pagada", "Esta renovación ya se pagó hace un momento. ¡Gracias!"))
        val env = if (provider == Payments.PRACTICE) Payments.PRACTICE else pay.creds(repo, provider)?.env ?: return Page(PayHtml.result(false, "No disponible", "El negocio no tiene el cobro listo."))
        val usd = if (paypal) Payments.usd(amount, st.payPaypalRate) else 0
        val pid = pay.start(biz, repo, Op.StartPayment(Payments.RENEWAL, provider, env, pay.newOrder(), null, a.memberId, m.clientName, m.phone,
            "Membresía ${m.planName}", amount, usd = usd, autoPayId = a.id))
        val p = repo.db.paymentQueries.byId(pid).executeAsOne()
        if (save) repo.metaPut(consentKey(pid), json.encodeToString(Consent.serializer(), consent))
        val back = "$origin/v1/pago/m.${a.linkCode}/${p.orderNumber}"
        return when (provider) {
            Payments.PRACTICE -> Page(PayHtml.practiceFor(name, "Membresía ${m.planName} · ${m.clientName}", Money.format(amount, st.currencySymbol), "$back/practica",
                cards = if (save) AutoRenew.PRACTICE_CARDS else emptyList()))
            Payments.PAYPAL -> {
                val k = pay.paypalKeysOf(repo) ?: return Page(PayHtml.result(false, "No disponible", "El negocio no tiene PayPal listo."))
                val (orderId, approve) = pay.paypalCreate(k, p.orderNumber, usd, "Membresía ${m.planName} · $name", "$back/vuelta", "$back/cancelado", name, vault = save)
                repo.metaPut("paysk.${p.id}", orderId)
                Page(redirect = approve)
            }
            else -> {
                val c = pay.creds(repo, Payments.AZUL) ?: return Page(PayHtml.result(false, "No disponible", "El negocio no tiene Azul listo."))
                Page(PayHtml.redirect("Azul", PayEngine.azulPage(c.env), PayEngine.azulForm(c, p.orderNumber, amount, "$back/aprobado", "$back/rechazado", "$back/cancelado", save)))
            }
        }
    }

    /** Vuelve del banco después de pagar la renovación en la página: se anota (y, si se aprobó, se renueva y se guarda la tarjeta). */
    fun payReturn(code: String, order: String, result: String, params: Map<String, String>): String {
        val (_, repo, a) = linkOf(code, open = false)
        val p = repo.db.paymentQueries.byOrder(order).executeAsOneOrNull()?.takeIf { it.autoPayId == a.id }
            ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pago")
        val st = repo.currentSettings()
        val o: PayOutcome? = if (p.provider == Payments.PRACTICE) {
            when {
                p.status != Payments.PENDING -> null
                result == "cancelado" -> PayOutcome(Payments.DECLINED, message = "Cancelaste el pago")
                !st.payPractice -> PayOutcome(Payments.DECLINED, message = "La práctica está apagada")
                params["r"] == "ok" -> {
                    val saved = getMeta(repo, consentKey(p.id), Consent.serializer())
                    val v = saved?.let { AutoRenew.practiceVault(params["tarjeta"].orEmpty()) }
                    PayOutcome(Payments.APPROVED, "PR" + Secure.digits(4), v?.let { Payments.cardLabel(it.brand, it.last4) } ?: "Visa ••1111", "PRACTICA", vault = v)
                }
                else -> PayOutcome(Payments.DECLINED, card = "Visa ••0002", message = "Fondos insuficientes (práctica)")
            }.also { if (it != null) pay.record(repo, p, it) }
        } else reservas.settle(repo, st, p, result, params)
        val now = repo.db.paymentQueries.byId(p.id).executeAsOne()
        val ok = now.status == Payments.APPROVED || o?.status == Payments.APPROVED
        return "/v1/tarjeta-socio/${a.linkCode}/listo?pago=" + (if (!ok) "no" else if (p.provider == Payments.PRACTICE) "practica" else "ok")
    }

    /** La página final después de pagar. [result]: ok, practica o no. */
    fun done(code: String, result: String): String {
        val (biz, repo, a) = runCatching { linkOf(code, open = false) }.getOrElse { return PayHtml.result(false, "Enlace no disponible", it.message ?: "") }
        val m = repo.autoMember(a.kind, a.memberId)
        val name = bizName(biz, repo)
        val ok = result == "ok" || result == "practica"
        if (ok && result == "practica") {
            val saved = a.active == 1L && (a.brand.isNotBlank() || a.last4.isNotBlank())
            return PayHtml.result(true, "Pago de práctica aprobado", "Era una prueba: no se cobró nada, no se hizo venta ni factura y tu membresía no cambió." +
                if (saved) " La ${Payments.cardLabel(a.brand, a.last4)} de prueba quedó guardada para probar el cobro automático." else "")
        }
        if (!ok) return PayHtml.result(false, "No se completó el pago", "El banco no aprobó el pago o lo cancelaste. Vuelve al enlace para intentarlo otra vez, o escríbele a $name.")
        val saved = a.active == 1L && (a.brand.isNotBlank() || a.last4.isNotBlank())
        return PayHtml.result(true, "¡Listo! Membresía renovada", "Tu membresía ${m?.planName.orEmpty()} quedó pagada hasta el ${m?.let { Time.longDate(it.paidUntil) }.orEmpty()}." +
            if (saved) " Desde ahora se renueva sola cada mes con tu ${Payments.cardLabel(a.brand, a.last4)}." else "")
    }

    /** Vuelve del banco (o de la práctica) después de "Solo guardar mi tarjeta" (sin cobrar). */
    fun saveBack(code: String, res: String, params: Map<String, String>): String {
        val (biz, repo, a) = runCatching { linkOf(code) }.getOrElse { return PayHtml.result(false, "Enlace no disponible", it.message ?: "") }
        val consent = getMeta(repo, saveKey(a.linkCode), Consent.serializer())
            ?: return PayHtml.result(false, "No se guardó la tarjeta", "Vuelve al enlace e inténtalo otra vez.")
        val st = repo.currentSettings()
        val o: PayOutcome = when {
            res == "cancelado" -> return PayHtml.result(false, "No se guardó la tarjeta", "Cancelaste. No se guardó nada.")
            res == "practica" && st.payPractice -> if (params["r"] == "ok") PayOutcome(Payments.APPROVED, vault = AutoRenew.practiceVault(params["tarjeta"].orEmpty()))
                else PayOutcome(Payments.DECLINED, message = "La tarjeta no se pudo guardar (práctica)")
            res == "aprobado" || res == "rechazado" -> pay.creds(repo, Payments.AZUL)?.let { PayEngine.azulTokenCheck(it, params) }
                ?: PayOutcome(Payments.DECLINED, message = "Azul no está disponible", verified = false)
            else -> PayOutcome(Payments.DECLINED, message = "Respuesta desconocida", verified = false)
        }
        if (!o.verified) return PayHtml.result(false, "No pudimos confirmar la tarjeta", "Vuelve al enlace e inténtalo otra vez.")
        val v = o.vault
        if (o.status != Payments.APPROVED || v == null) return PayHtml.result(false, "No se guardó la tarjeta", o.message.ifBlank { "El banco no la aceptó" } + ".")
        if (Payments.cardExpired(v.expires, System.currentTimeMillis())) return PayHtml.result(false, "Tarjeta vencida", "Esa tarjeta está vencida. Usa otra.")
        store(repo, a, if (res == "practica") Payments.PRACTICE else Payments.AZUL, v, consent)
        repo.metaPut(saveKey(a.linkCode), "")
        val m = repo.autoMember(a.kind, a.memberId)
        return PayHtml.result(true, "Tarjeta guardada", "Hoy no se cobró nada. Tu membresía ${m?.planName.orEmpty()} se renueva sola" +
            (m?.let { " el ${Time.longDate(it.paidUntil)}" } ?: "") + " con tu ${Payments.cardLabel(v.brand, v.last4)}. Gracias por elegir ${bizName(biz, repo)}.")
    }

    // ---------- Renovación pagada (en la página o con el cobro automático) ----------

    /** Se aprobó la renovación pagada en la página del enlace: se guarda la tarjeta (si lo pidió) y se registra la renovación. */
    fun onPaid(repo: Repository, p: Payment, o: PayOutcome) {
        val id = p.autoPayId ?: return
        // Los cobros automáticos se registran por su propio camino ([finish]).
        if (repo.db.autoPayQueries.chargeByPayment(p.id).executeAsOneOrNull() != null) return
        val a = repo.db.autoPayQueries.byId(id).executeAsOneOrNull() ?: return
        val consent = getMeta(repo, consentKey(p.id), Consent.serializer())
        val v = o.vault
        if (consent != null && v != null && !Payments.cardExpired(v.expires, System.currentTimeMillis())) runCatching { store(repo, a, p.provider, v, consent) }
            .onFailure { log.error("No se pudo guardar la tarjeta del pago {}", p.id, it) }
        repo.metaPut(consentKey(p.id), "")
        renew(repo, p.id)
    }

    /**
     * Registra la renovación de un cobro aprobado (la venta del plan, como en la caja). Si no se puede (por ejemplo, el comprobante
     * no se pudo firmar), el cobro queda aprobado para aplicarlo en la caja y la membresía dice qué falta. Devuelve el id de la venta.
     */
    fun renew(repo: Repository, paymentId: Long): Long? {
        val p = repo.db.paymentQueries.byId(paymentId).executeAsOneOrNull() ?: return null
        val a = p.autoPayId?.let { repo.db.autoPayQueries.byId(it).executeAsOneOrNull() } ?: return null
        val had = p.saleId
        val r = runCatching { repo.applyLocal(Op.AutoPayRenew(p.id), "Cobro automático", "Nube", a.branchId) }
        val saleId = r.getOrNull()?.let { (it as? JsonPrimitive)?.longOrNull }
        // Práctica: no hay venta (queda anotado como práctica; la membresía no cambia).
        if (saleId == 0L) return null
        if (saleId == null) {
            val why = r.exceptionOrNull()?.message.orEmpty()
            log.warn("Se cobró la membresía {} pero no se pudo registrar la venta: {}", a.id, why)
            runCatching {
                repo.applyLocal(Op.AutoPayState(a.id, Payments.AUTO_PENDING_SALE, "Se cobró ${Money.format(p.amount, repo.currentSettings().currencySymbol)}: falta registrar la renovación en la caja" +
                    (if (why.isNotBlank()) " ($why)" else "")), "Cobro automático", "Nube", a.branchId)
            }
            return null
        }
        if (had == null) receipt(repo, a, p, saleId)
        return saleId
    }

    /** Recibo por correo al cliente (si tiene correo). */
    private fun receipt(repo: Repository, a: AutoPay, p: Payment, saleId: Long) = runCatching {
        val m = repo.autoMember(a.kind, a.memberId) ?: return@runCatching
        val to = repo.db.clientQueries.selectById(m.clientId).executeAsOneOrNull()?.email?.trim()?.takeIf { '@' in it } ?: return@runCatching
        val st = repo.currentSettings()
        val sale = repo.db.saleQueries.selectById(saleId).executeAsOneOrNull()
        val name = st.businessName.ifBlank { "el negocio" }
        val card = p.card.ifBlank { Payments.cardLabel(a.brand, a.last4) }
        s.mail.send(to, "$name · Tu membresía se renovó", buildString {
            append("Hola ${m.clientName.substringBefore(' ')},\n\n")
            append("Renovamos tu membresía ${m.planName} en $name.\n")
            append("Cobramos ${Money.format(p.amount, st.currencySymbol)} a tu $card. Pagada hasta el ${Time.longDate(m.paidUntil)}.\n")
            sale?.let { append("Recibo: venta #${it.number}.\n") }
            append("\nSi quieres quitar la tarjeta o cancelar la membresía, escríbele a $name.")
        })
    }.onFailure { log.warn("No se pudo enviar el recibo de la membresía {}: {}", a.id, it.message) }

    /**
     * Correo al cliente cuando su cobro automático no pasó ([c], ya anotado) o cuando su tarjeta está vencida ([c] null): el motivo,
     * cuándo se vuelve a intentar (o que ya no se cobra sola) y el enlace para pagar o cambiar la tarjeta. Una sola vez por [key]
     * (aunque la tarea corra dos veces). Sin correo del cliente no se manda nada: queda el aviso por WhatsApp de "Por renovar".
     */
    private fun failMail(biz: Long, repo: Repository, a: AutoPay, key: String, c: AutoCharge?) = runCatching {
        if (!repo.metaGet(key).isNullOrBlank()) return@runCatching
        val m = repo.autoMember(a.kind, a.memberId)
        val to = repo.db.clientQueries.selectById(m?.clientId ?: a.clientId).executeAsOneOrNull()?.email?.trim()?.takeIf { '@' in it } ?: return@runCatching
        repo.metaPut(key, System.currentTimeMillis().toString())
        val now = repo.db.autoPayQueries.byId(a.id).executeAsOneOrNull() ?: a
        val st = repo.currentSettings()
        val name = bizName(biz, repo).ifBlank { "el negocio" }
        val card = Payments.cardLabel(now.brand, now.last4)
        val plan = m?.planName?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        val url = retryLink(biz, repo, now)
        val practice = (c?.provider ?: now.provider) == Payments.PRACTICE
        s.mail.send(to, "$name: no pudimos cobrar tu membresía", buildString {
            append("Hola ${(m?.clientName ?: now.clientName).substringBefore(' ')},\n\n")
            if (c == null) {
                append("Tu $card, guardada para renovar tu membresía$plan en $name, está vencida, así que no la cobramos.\n")
            } else {
                val why = c.reason.ifBlank { "El banco no aprobó el pago" }.trimEnd('.').replaceFirstChar { it.lowercase() }
                append("No pudimos cobrar la renovación de tu membresía$plan en $name.\n")
                append("Intentamos cobrar ${Money.format(c.amount, st.currencySymbol)} a tu $card y el banco respondió: $why.\n")
                val next = now.nextTryAt
                if (now.state == Payments.AUTO_FAILED && next != null) append("Lo intentamos otra vez el ${Time.longDate(next)}.\n")
                else append("Ese fue el último intento: ya no la cobramos sola.\n")
            }
            if (url.isNotBlank()) append("\nPara pagar ahora o cambiar tu tarjeta, entra aquí:\n$url\n")
            else append("\nPara pagar o cambiar tu tarjeta, escríbele a $name.\n")
            append("\nSi tienes preguntas, escríbele a $name.")
            if (practice) append("\n\n(Modo práctica: no se cobró nada.)")
        })
    }.onFailure { log.warn("No se pudo enviar el aviso del cobro de la membresía {}: {}", a.id, it.message) }

    // ---------- Cobro automático (cada día) ----------

    /** Todos los negocios anotados. Devuelve cuántas membresías se cobraron. */
    fun runAll(now: Long = System.currentTimeMillis()): Int {
        var ok = 0
        val ids = s.control.setting(REGISTRY).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
        for (id in ids) runCatching { ok += run(id, now) }.onFailure { log.error("Falló el cobro de membresías del negocio {}", id, it) }
        if (ok > 0) log.info("Membresías cobradas solas: {}", ok)
        return ok
    }

    /** Lo que quedó sin respuesta en todos los negocios anotados (cada 15 minutos). */
    fun resolveAll(now: Long = System.currentTimeMillis()) {
        val ids = s.control.setting(REGISTRY).orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }
        for (id in ids) runCatching {
            if (!s.tenants.exists(id)) return@runCatching
            s.tenants.use(id) { repo -> synchronized(repo) { resolveUnsure(id, repo, now); finishPending(repo) } }
        }.onFailure { log.error("Falló la revisión de cobros de membresías del negocio {}", id, it) }
    }

    /** Un negocio: primero se aclara lo que quedó sin respuesta; después, los cobros que tocan hoy. Devuelve cuántos se aprobaron. */
    fun run(business: Long, now: Long = System.currentTimeMillis()): Int {
        val biz = s.control.business(business) ?: return 0
        if (biz.suspended || !s.tenants.exists(business)) return 0
        val ent = s.entitlements(business)
        if (PlanState.valueOf(ent.state) in setOf(PlanState.READ_ONLY, PlanState.SUSPENDED) || Modules.MEMBERSHIPS !in ent.modules) return 0
        return s.tenants.use(business) { repo ->
            synchronized(repo) {
                resolveUnsure(business, repo, now)
                finishPending(repo)
                // Con el interruptor del negocio apagado no se cobra nada (quedan los avisos de "Por renovar" de siempre).
                if (!repo.currentSettings().payAutoMembers) return@use 0
                var ok = 0
                for (a in repo.db.autoPayQueries.active().executeAsList()) {
                    runCatching { if (handle(business, repo, a, now) == "cobrado") ok++ }.onFailure { log.error("Falló el cobro automático de la membresía {}", a.id, it) }
                }
                ok
            }
        }
    }

    private fun handle(biz: Long, repo: Repository, a: AutoPay, now: Long): String? {
        val m = repo.autoMember(a.kind, a.memberId)
        if (m == null) { repo.applyLocal(Op.AutoPayState(a.id, Payments.AUTO_OFF, "La membresía ya no existe", active = false), "Cobro automático", "Nube", a.branchId); return null }
        if (!m.live) return null
        val due = m.paidUntil
        val late = Math.floorDiv(Time.startOfDay(now) - Time.startOfDay(due), DAY).toInt()
        // Todavía no vence; o venció hace tanto que ya no le toca (se renueva a mano).
        if (late < 0 || late > Payments.AUTO_RETRY_DAYS.last() + 1) return null
        if (Payments.cardExpired(a.expires, due)) {
            repo.applyLocal(Op.AutoPayState(a.id, Payments.AUTO_EXPIRED_CARD, "Tarjeta vencida", active = false), "Cobro automático", "Nube", a.branchId)
            failMail(biz, repo, a, expiredMailKey(a.id, due), null)
            return null
        }
        val v = vault(repo, a.id)
        if (v == null || !ready(repo, v.provider)) {
            val why = if (v == null) "Falta la tarjeta: envíale el enlace otra vez" else "${Payments.providerName(v.provider)} no está listo para cobrar solo (revisa Más → Cobros en línea)"
            if (a.reason != why) repo.applyLocal(Op.AutoPayState(a.id, Payments.AUTO_FAILED, why), "Cobro automático", "Nube", a.branchId)
            return null
        }
        val tries = repo.db.autoPayQueries.charges(a.id, due).executeAsList()
        if (tries.any { it.state != "fallo" }) return null
        val n = tries.size
        if (n >= Payments.AUTO_RETRY_DAYS.size || late < Payments.AUTO_RETRY_DAYS[n]) return null
        // El cliente está pagando (o acaba de pagar) en la página del enlace: no se cobra encima.
        val busy = repo.db.paymentQueries.byAutoPay(a.id, 5).executeAsList().any {
            repo.db.autoPayQueries.chargeByPayment(it.id).executeAsOneOrNull() == null &&
                ((it.status == Payments.PENDING && now - it.createdAt < 30 * 60_000L) || (it.status == Payments.APPROVED && now - it.updatedAt < DAY))
        }
        if (busy) return null
        val amount = repo.autoAmount(a.kind, m.productId)
        if (amount == null || amount <= 0) {
            repo.applyLocal(Op.AutoPayState(a.id, Payments.AUTO_FAILED, "El plan de la membresía ya no existe"), "Cobro automático", "Nube", a.branchId); return null
        }
        return charge(biz, repo, a, v, due, n + 1, amount, now)
    }

    /** Un intento: se aparta (y se crea su cobro) ANTES de llamar al banco. null = otro ya tenía ese intento. */
    private fun charge(biz: Long, repo: Repository, a: AutoPay, v: Vault, due: Long, attempt: Int, amount: Long, now: Long): String? {
        val st = repo.currentSettings()
        val usd = if (v.provider == Payments.PAYPAL) Payments.usd(amount, st.payPaypalRate).takeIf { it > 0 } ?: return null else 0
        val env = if (v.provider == Payments.PRACTICE) Payments.PRACTICE else pay.creds(repo, v.provider)?.env ?: return null
        // Si el banco está cortado (no contesta), no se aparta un intento en balde: se prueba en la próxima vuelta.
        if (v.provider != Payments.PRACTICE) pay.ensureUp(v.provider, env == PayEngine.REAL)
        val order = pay.newOrder()
        val claimed = repo.applyLocal(Op.AutoPayCharge(a.id, due, attempt, order, v.provider, env, amount, usd), "Cobro automático", "Nube", a.branchId)
        val chargeId = (claimed as? JsonPrimitive)?.longOrNull ?: return null
        val c = repo.db.autoPayQueries.chargeById(chargeId).executeAsOne()
        log.info("Cobro automático de membresía: {} · intento {} · orden {}", a.id, attempt, order)
        val o = runCatching { send(repo, a, v, c, usd) }.onFailure { log.warn("El cobro {} no tuvo respuesta: {}", order, it.message) }.getOrNull()
        val done = finish(biz, repo, c, o)
        return if (done == "sin_respuesta") resolveOne(biz, repo, repo.db.autoPayQueries.chargeById(chargeId).executeAsOne(), now) else done
    }

    /** Habla con el banco. null = no se sabe si se cobró. */
    private fun send(repo: Repository, a: AutoPay, v: Vault, c: AutoCharge, usd: Long): PayOutcome? = when (v.provider) {
        Payments.AZUL -> pay.azulApiKeysOf(repo)?.let { pay.azulSaleToken(it, v.token, c.orderNumber, c.amount) }
        Payments.PAYPAL -> pay.paypalKeysOf(repo)?.let { k ->
            pay.paypalChargeVault(k, v.token, c.orderNumber, usd, "Membresía · " + repo.currentSettings().businessName)?.let { (o, pedido) ->
                if (pedido.isNotBlank() && c.paymentId != null) repo.metaPut("paysk.${c.paymentId}", pedido)
                o
            }
        }
        else -> practiceCharge(a)
    }

    /** Práctica: la tarjeta ••9995 sale "fondos insuficientes"; las demás se aprueban. Nada se cobra de verdad. */
    private fun practiceCharge(a: AutoPay): PayOutcome =
        if (a.last4 == "9995") PayOutcome(Payments.DECLINED, card = Payments.cardLabel(a.brand, a.last4), message = PayEngine.declineText("51", "") + " (práctica)")
        else PayOutcome(Payments.APPROVED, "PR" + Secure.digits(4), Payments.cardLabel(a.brand, a.last4) + " (práctica)", "PRACTICA")

    /**
     * Anota lo que dijo el banco; si se cobró, registra la renovación; si no, le avisa al cliente por correo. Devuelve cómo quedó
     * (cobrado, practica, fallo o sin_respuesta).
     */
    private fun finish(biz: Long, repo: Repository, c: AutoCharge, o: PayOutcome?): String {
        val unsure = o == null || !o.verified || (o.status == Payments.PENDING && c.provider != Payments.PAYPAL)
        val status = if (o == null || unsure) Payments.PENDING else if (o.status == Payments.APPROVED) Payments.APPROVED else Payments.DECLINED
        val r = repo.applyLocal(Op.AutoPayResult(c.id, status, o?.authCode.orEmpty(), o?.card.orEmpty(),
            o?.message?.takeIf { status != Payments.APPROVED }?.ifBlank { null } ?: if (status == Payments.DECLINED) "El banco no aprobó el pago" else "", o?.ref.orEmpty(), unsure),
            "Cobro automático", "Nube", MAIN_BRANCH)
        val state = (r as? JsonPrimitive)?.contentOrNull.orEmpty()
        if (state == "cobrado") c.paymentId?.let { renew(repo, it) }
        if (state == "fallo") repo.db.autoPayQueries.byId(c.autoPayId).executeAsOneOrNull()?.let { failMail(biz, repo, it, failMailKey(c.id), repo.db.autoPayQueries.chargeById(c.id).executeAsOne()) }
        return state
    }

    /**
     * Intentos que quedaron sin respuesta (o cortados a la mitad hace más de 10 minutos): se le pregunta al banco cómo quedaron.
     * Si todavía no se sabe, se deja como está: NUNCA se cobra otra vez mientras tanto.
     */
    fun resolveUnsure(biz: Long, repo: Repository, now: Long = System.currentTimeMillis()): Int {
        var n = 0
        for (c in repo.db.autoPayQueries.unsure(now - 10 * 60_000L).executeAsList()) if (resolveOne(biz, repo, c, now) != "sin_respuesta") n++
        return n
    }

    private fun resolveOne(biz: Long, repo: Repository, c: AutoCharge, now: Long): String {
        val o = runCatching { statusOf(repo, c, now) }.getOrNull()
            ?: return finish(biz, repo, c, null)
        return finish(biz, repo, c, if (o.status == Payments.EXPIRED) o.copy(status = Payments.DECLINED, message = "El banco no recibió el cobro") else o)
    }

    /** Pregunta al banco por un intento, sin cobrar nada nuevo. null = no se pudo saber. */
    private fun statusOf(repo: Repository, c: AutoCharge, now: Long): PayOutcome? = when (c.provider) {
        Payments.AZUL -> pay.azulApiKeysOf(repo)?.let { pay.azulVerify(it, c.orderNumber, c.amount) }
        Payments.PAYPAL -> {
            val k = pay.paypalKeysOf(repo)
            val p = c.paymentId?.let { repo.db.paymentQueries.byId(it).executeAsOneOrNull() }
            val pedido = c.paymentId?.let { repo.metaGet("paysk.$it") }.orEmpty()
            when {
                k == null || p == null -> null
                pedido.isNotBlank() -> pay.paypalOrder(k, pedido, p.usd)?.let { if (it.status == Payments.PENDING) it.copy(status = Payments.DECLINED) else it }
                // Sin número de pedido: se repite con el MISMO PayPal-Request-Id (PayPal devuelve el mismo pedido, no cobra otra vez; lo guarda 6 horas).
                now - c.createdAt < 5 * 3_600_000L -> vault(repo, c.autoPayId)?.let { v ->
                    pay.paypalChargeVault(k, v.token, c.orderNumber, p.usd, "Membresía · " + repo.currentSettings().businessName)?.let { (o, ped) ->
                        if (ped.isNotBlank()) repo.metaPut("paysk.${p.id}", ped); o
                    }
                }
                else -> null
            }
        }
        // La práctica no habla con nadie: lo que se cortó a la mitad, no se cobró.
        else -> PayOutcome(Payments.EXPIRED)
    }

    /** Cobros aprobados cuya renovación no se pudo registrar: se intenta otra vez (si nadie la registró en la caja). */
    fun finishPending(repo: Repository) {
        for (id in repo.db.autoPayQueries.paidWithoutSale().executeAsList()) renew(repo, id)
    }
}
