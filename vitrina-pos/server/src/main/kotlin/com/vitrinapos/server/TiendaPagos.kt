package com.vitrinapos.server

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopPay
import com.vitrinapos.data.lines
import com.vitrinapos.data.shopCheck
import com.vitrinapos.data.shopLinkOf
import com.vitrinapos.data.shopPointsAvailable
import com.vitrinapos.data.toWeigh
import com.vitrinapos.db.Payment
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.host
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// ================= Vitrina Pedidos, fase 3: "Tarjeta ahora", los puntos y el fiao en la app =================
// "Tarjeta ahora" paga en la pasarela del negocio (Azul, CardNET o la práctica) con el mismo motor de los depósitos de las
// reservas (PayEngine): la tarjeta se escribe en la página del banco y aquí solo llega su respuesta comprobada. El pedido
// espera en tienda_pago (nunca llega al tablero) y entra al negocio Nuevo y pagado cuando el banco aprueba.
// Los puntos y el fiao son del cliente del negocio vinculado con la cuenta (shopLink): la nube vincula sola la cuenta cuyo
// correo confirmado es el de un cliente; por teléfono lo confirma el negocio.

/** Lo de la cuenta del cliente en un negocio: si está vinculada, sus puntos y su fiao disponible. */
@Serializable data class PubShopMine(
    val linked: Boolean, val client: String = "", val points: Long = 0, val pointsMoney: Long = 0, val pointValue: Long = 0, val minRedeem: Long = 0,
    val pointsOn: Boolean = false, val credit: Boolean = false, val creditAvailable: Long = 0,
)
/** Cómo va el pago de un pedido con "Tarjeta ahora" (la página del resultado). */
@Serializable data class PubShopPay(
    val code: String, val state: String, val title: String, val message: String, val amount: Long, val currency: String, val business: String,
    val path: String, val retry: String, val tries: Int, val canRetry: Boolean, val number: Long = 0,
)

class TiendaPagos(private val s: VitrinaServer, private val t: Tienda) {
    private val json = Json(Op.json) { encodeDefaults = true }
    private val payLimit = RateLimiter(10)

    private fun <T> db(block: (java.sql.Connection) -> T): T = s.control.txOwn(block)

    // ---------- La cuenta en el negocio: vínculo, puntos y fiao ----------

    /**
     * El cliente del negocio vinculado con la cuenta. Si no hay vínculo y el correo confirmado de la cuenta es el de un solo
     * cliente, la nube los vincula sola (queda anotado como "mismo correo"). null = no está vinculada.
     */
    fun linkedClient(b: Tienda.Biz, me: Clientes.Customer): com.vitrinapos.db.Client? {
        val repo = b.repo
        repo.shopLinkOf(me.id)?.let { l -> return repo.db.clientQueries.selectById(l.clientId).executeAsOneOrNull()?.takeIf { it.archived == 0L } }
        // Un vínculo que el negocio quitó no vuelve solo.
        if (repo.db.shopQueries.linkAnyOfCustomer(me.id).executeAsOneOrNull() != null) return null
        val clients = repo.db.clientQueries.selectAll().executeAsList().filter { it.archived == 0L }.map { ShopPay.ClientRef(it.id, it.name, it.phone, it.email) }
        val pick = ShopPay.autoLink(me.email, me.verified, clients) ?: return null
        runCatching {
            repo.applyLocal(Op.LinkShopCustomer(me.id, pick.id, me.name, me.phone, me.email, verified = true, auto = true, user = "${Shop.BY} (mismo correo)"),
                Shop.BY, Shop.BY, MAIN_BRANCH)
        }.onFailure { return null }
        return repo.db.clientQueries.selectById(pick.id).executeAsOneOrNull()
    }

    fun mine(b: Tienda.Biz, me: Clientes.Customer?): PubShopMine {
        if (me == null) return PubShopMine(false)
        val client = linkedClient(b, me) ?: return PubShopMine(false)
        val st = b.settings
        val lc = Loyalty.of(st)
        val pointsOn = lc.on && b.cfg.points
        val pts = if (pointsOn) b.repo.shopPointsAvailable(client.id) else 0
        val owed = b.repo.db.saleQueries.balanceOfClient(client.id).executeAsOne()
        val credit = b.cfg.credit && client.creditLimit > 0
        return PubShopMine(true, client.name.substringBefore(' '), pts, Loyalty.value(lc, pts), lc.pointValue, lc.minRedeem, pointsOn, credit,
            if (credit) (client.creditLimit - owed).coerceAtLeast(0) else 0)
    }

    /**
     * "Vincular con su cuenta de Vitrina Pedidos" desde un equipo: la nube pone lo de la cuenta (nombre, teléfono, correo y si
     * está confirmado). Solo de una cuenta que ha pedido en este negocio (nadie ve los datos de una cuenta que no conoce).
     */
    fun enrichLink(repo: Repository, op: Op.LinkShopCustomer): Op.LinkShopCustomer {
        // Seguridad (fase 1): lo que manda un equipo no puede decir "lo vinculó la nube" ni "correo confirmado", ni poner un
        // correo: eso solo lo pone la nube. Y los datos de la cuenta se copian SOLO si esa cuenta ha pedido en este negocio
        // (antes bastaba con haberla vinculado una vez, y mandándolo dos veces se sacaban los datos de cualquier cuenta).
        val base = op.copy(auto = false, verified = false, email = "")
        if (op.clientId == null) return base
        if (repo.db.shopQueries.ofCustomer(op.customerId).executeAsList().isEmpty()) return base
        val c = t.clientes.account(op.customerId) ?: return base
        return base.copy(name = c.name, phone = c.phone, email = c.email, verified = c.verified)
    }

    // ---------- "Tarjeta ahora": el pedido espera el pago ----------

    /** El pedido revisado (como al guardarlo) espera aquí a que pague; devuelve a dónde ir para pagar. */
    fun start(b: Tienda.Biz, op: Op.PlaceShopOrder, me: Clientes.Customer?): PubShopPlaced {
        if (ShopPay.cardProvider(b.cfg, b.settings) == null) throw ApiError(HttpStatusCode.BadRequest, "Este negocio no está cobrando con tarjeta en la app ahora")
        val k = b.repo.shopCheck(op)
        sweep()
        db { c ->
            c.u("INSERT INTO tienda_pago(codigo, negocio_id, cliente_id, pedido, monto, vence) VALUES (?, ?, ?, ?, ?, now() + make_interval(mins => ?))",
                op.code, b.id, me?.id, json.encodeToString(Op.PlaceShopOrder.serializer(), op), k.due, ShopPay.PENDING_MINUTES.toInt())
        }
        return PubShopPlaced(op.code, 0, payPath(b, op.code), me != null, pay = true)
    }

    private fun payPath(b: Tienda.Biz, code: String) = "/v1/tienda/${b.settings.bookingSlug}/pagar/$code"
    private fun resultPath(b: Tienda.Biz, code: String) = Tienda.shopPath(b.settings.bookingSlug) + "/pago/$code"

    private class Pending(val code: String, val business: Long, val customer: Long?, val op: Op.PlaceShopOrder, val amount: Long, val tries: Int, val state: String,
        val message: String, val number: Long, val expired: Boolean)

    private fun pending(code: String): Pending? = db { c ->
        c.q("SELECT codigo, negocio_id, cliente_id, pedido, monto, intentos, estado, mensaje, numero, vence < now() FROM tienda_pago WHERE codigo = ?", code) {
            Pending(it.getString(1), it.getLong(2), it.getObject(3)?.let { _ -> it.getLong(3) }, json.decodeFromString(Op.PlaceShopOrder.serializer(), it.getString(4)),
                it.getLong(5), it.getInt(6), it.getString(7), it.getString(8), it.getLong(9), it.getBoolean(10))
        }.firstOrNull()
    }

    /** Los que nadie pagó a tiempo vencen (nunca llegan al tablero); los viejos se borran a los 2 días. */
    fun sweep() = db { c ->
        c.u("UPDATE tienda_pago SET estado = 'vencido', mensaje = 'No se completó el pago a tiempo' WHERE estado = 'pendiente' AND vence < now()")
        c.u("DELETE FROM tienda_pago WHERE creado < now() - interval '2 days'")
    }

    private fun setState(code: String, state: String, message: String, number: Long = 0) = db { c ->
        c.u("UPDATE tienda_pago SET estado = ?, mensaje = ?, numero = ? WHERE codigo = ?", state, message.take(200), number, code)
    }

    /**
     * La página que lleva al banco (o a la práctica) para pagar el pedido [code]. Cada intento es un cobro nuevo (como los
     * depósitos): los de antes siguen abiertos y, si el banco aprueba uno, el pedido entra una sola vez.
     */
    fun payPage(call: ApplicationCall, slug: String, code: String): String {
        if (!payLimit.allow("pagar:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
        if (!Shop.validCode(code)) throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        sweep()
        val p = pending(code) ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val b = t.biz(slug, taking = false)
        if (b.id != p.business) throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val back = resultPath(b, code)
        if (p.state != "pendiente") return PayHtml.back(back, if (p.state == "pagado") "Este pedido ya está pagado." else "Este pedido ya no espera pago.")
        if (p.tries >= 6) return PayHtml.back(back, "Hiciste muchos intentos. Elige otra forma de pago o escríbele al negocio por WhatsApp.")
        val provider = ShopPay.cardProvider(b.cfg, b.settings) ?: return PayHtml.back(back, "El negocio ya no cobra con tarjeta en la app. Elige otra forma de pago.")
        // Se revisa otra vez (precios, existencia, puntos): se cobra lo de ahora.
        val k = try { b.repo.shopCheck(p.op) } catch (e: RuleException) { setState(code, "fallido", e.message ?: "No se pudo hacer el pedido"); return PayHtml.back(back, e.message ?: "No se pudo hacer el pedido") }
        val env = if (provider == Payments.PRACTICE) Payments.PRACTICE else s.pay.creds(b.repo, provider)?.env ?: return PayHtml.back(back, "El negocio no tiene el cobro en línea listo.")
        val pid = s.pay.start(b.id, b.repo, Op.StartPayment(Payments.SHOP, provider, env, s.pay.newOrder(), null, null, k.name, p.op.phone.trim().take(30),
            "Pedido Vitrina Pedidos · $code", k.due))
        db { c -> c.u("UPDATE tienda_pago SET intentos = intentos + 1, monto = ? WHERE codigo = ?", k.due, code) }
        val pay = b.repo.db.paymentQueries.byId(pid).executeAsOne()
        return bankPage(call, b, pay, "${origin(call)}/v1/pago/t.$code/${pay.orderNumber}")
    }

    private fun bankPage(call: ApplicationCall, b: Tienda.Biz, p: Payment, back: String): String = when (p.provider) {
        Payments.PRACTICE -> PayHtml.practice(b.name, p, b.settings.currencySymbol, "$back/practica")
        Payments.AZUL -> {
            val c = s.pay.creds(b.repo, p.provider) ?: throw ApiError(HttpStatusCode.Gone, "El negocio no tiene el cobro en línea listo")
            PayHtml.redirect("Azul", PayEngine.azulPage(c.env), PayEngine.azulForm(c, p.orderNumber, p.amount, "$back/aprobado", "$back/rechazado", "$back/cancelado"))
        }
        else -> {
            val c = s.pay.creds(b.repo, p.provider) ?: throw ApiError(HttpStatusCode.Gone, "El negocio no tiene el cobro en línea listo")
            val (session, sk) = s.pay.cardnetSession(c, p.orderNumber, p.amount, "$back/vuelta", "$back/cancelado", call.ip())
            b.repo.metaPut("paysk.${p.id}", "$session|$sk")
            PayHtml.redirect("CardNET", PayEngine.cardnetBase(c.env) + "/authorize", linkedMapOf("SESSION" to session))
        }
    }

    private fun origin(call: ApplicationCall): String {
        val host = call.request.host()
        val local = host == "localhost" || host.startsWith("127.") || host == "0.0.0.0"
        val port = call.request.local.serverPort.takeIf { local && it != 80 && it != 443 }
        return (if (local) "http://" else "https://") + host + (port?.let { ":$it" } ?: "")
    }

    /**
     * El banco devuelve al cliente (…/v1/pago/t.<clave>/<orden>/<resultado>): [settle] revisa la respuesta y la anota (lo de
     * los depósitos). Aprobado, el pedido entra al negocio pagado. Devuelve a dónde ir (la página del resultado).
     */
    fun payReturn(code: String, order: String, settle: (Repository, AppSettings, Payment) -> PayOutcome?): String {
        val p = pending(code.uppercase()) ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val b = t.bizById(p.business) ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val pay = b.repo.db.paymentQueries.byOrder(order).executeAsOneOrNull()?.takeIf { it.kind == Payments.SHOP && it.concept.endsWith(p.code) }
            ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pago")
        val outcome = settle(b.repo, b.settings, pay)
        if (outcome?.status == Payments.APPROVED) placePaid(b, p, pay.id)
        return resultPath(b, p.code) + "?r=" + (if (outcome?.status == Payments.APPROVED) "ok" else "no")
    }

    /** El pago se aprobó: el pedido entra al negocio (una sola vez) como Nuevo y pagado, y queda en Mis pedidos. */
    private fun placePaid(b: Tienda.Biz, p: Pending, paymentId: Long) {
        if (p.state == "pagado") return
        try {
            val (result, _) = b.repo.applyLocalOnce(p.op.copy(paymentId = paymentId), Shop.BY, Shop.BY, MAIN_BRANCH, opId = "tienda-${p.code}")
            val id = result.toString().trim('"').toLong()
            val d = b.repo.db.deliveryQueries.byId(id).executeAsOne()
            setState(p.code, "pagado", "", d.number)
            p.customer?.let { cid ->
                runCatching { t.clientes.recordOrder(cid, b.id, p.code, d.number, d.total, Clientes.articles(d.lines(), d.toWeigh().toSet())) }
            }
        } catch (e: RuleException) {
            // Se cobró pero el pedido ya no se pudo hacer (se acabó algo mientras pagaba): el cobro queda aprobado en Cobros en
            // línea para devolverlo, y el cliente lo ve.
            setState(p.code, "fallido", "Se cobró, pero el pedido no se pudo hacer: ${e.message}. ${b.name} te devolverá el dinero.")
        }
    }

    /** La página del resultado: pagado (con el enlace del seguimiento), rechazado (intentar otra vez u otra forma de pago) o vencido. */
    fun status(slug: String, code: String): PubShopPay {
        if (!Shop.validCode(code)) throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        sweep()
        val p = pending(code) ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val b = t.biz(slug, taking = false)
        if (b.id != p.business) throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val pays = b.repo.db.paymentQueries.recentShop("Pedido Vitrina Pedidos · ${p.code}").executeAsList()
        val last = pays.firstOrNull()
        val sym = b.settings.currencySymbol
        val track = Tienda.shopPath(b.settings.bookingSlug) + "/p/${p.code}"
        // Un cobro aprobado que el regreso no alcanzó a anotar (el cliente cerró la página del banco): el pedido entra ahora.
        if (p.state == "pendiente" || p.state == "vencido") pays.firstOrNull { it.status == Payments.APPROVED }?.let { placePaid(b, p, it.id); return status(slug, code) }
        val (title, message) = when (p.state) {
            "pagado" -> "¡Pago aprobado!" to "Tu pedido #${p.number} ya le llegó a ${b.name}. Te avisamos cuando lo acepten."
            "fallido" -> "No se pudo hacer el pedido" to p.message
            "vencido" -> "El pedido venció" to "No se completó el pago en ${ShopPay.PENDING_MINUTES} minutos. Vuelve a la tienda para pedir otra vez."
            else -> if (last?.status == Payments.DECLINED) "El banco no aprobó el pago" to (last.message.ifBlank { "Prueba con otra tarjeta o elige otra forma de pago." })
            else "Esperando tu pago" to "Si ya pagaste, espera un momento: el banco nos avisa."
        }
        return PubShopPay(p.code, p.state, title, message, p.amount, sym, b.name, if (p.state == "pagado") track else "", payPath(b, p.code), p.tries,
            p.state == "pendiente" && p.tries < 6, p.number)
    }
}
