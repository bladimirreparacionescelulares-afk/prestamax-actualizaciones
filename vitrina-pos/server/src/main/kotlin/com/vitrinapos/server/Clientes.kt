package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.Money
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.lines
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.net.Message
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import java.sql.Connection
import java.sql.ResultSet

// ================= Vitrina Pedidos, fase 2: las cuentas de los clientes =================
// Un cliente crea su cuenta con su nombre, teléfono, correo y contraseña; confirma el correo con un código de 6 números;
// guarda sus direcciones y sus negocios favoritos; ve sus pedidos de todos los negocios y repite uno. Las cuentas viven en
// la base de control (no en cada negocio): el pedido sigue siendo del negocio (shopOrder.customerId) y aquí solo se anota
// en qué negocio lo hizo (cliente_pedido) para "Mis pedidos".
// La sesión es una ficha que guarda la página (Authorization: Bearer, como los equipos y el panel); aquí solo queda su
// huella, así salir, cambiar la contraseña o borrar la cuenta la cierran de verdad.

@Serializable data class CliRegisterReq(val name: String, val phone: String, val email: String, val password: String, val website: String = "")
@Serializable data class CliLoginReq(val email: String, val password: String)
@Serializable data class CliCodeReq(val code: String)
@Serializable data class CliEmailReq(val email: String)
@Serializable data class CliResetReq(val email: String, val code: String, val password: String)
@Serializable data class CliPasswordReq(val password: String)
@Serializable data class CliProfileReq(val name: String, val phone: String)
@Serializable data class CliAddress(
    val id: Long = 0, val label: String = "Casa", val address: String, val reference: String = "", val zone: String = "", val lat: Double? = null, val lng: Double? = null,
)
@Serializable data class CliMe(
    val id: Long, val name: String, val phone: String, val email: String, val verified: Boolean, val addresses: List<CliAddress>, val favorites: List<String>,
)
@Serializable data class CliSession(val token: String, val me: CliMe)
@Serializable data class CliFavReq(val slug: String, val on: Boolean)
@Serializable data class CliOrder(
    val id: Long, val slug: String, val business: String, val code: String, val number: Long, val status: String, val statusText: String, val emoji: String,
    val total: Long, val items: Int, val at: Long, val done: Boolean, val path: String, val currency: String, val canRepeat: Boolean,
    /** Cuándo llega ("4:50–5:05", vacío si no se sabe), el paso en que va (0 recibido … 3 en camino, 4 entregado, −1 anulado) y la categoría del negocio. */
    val arrive: String = "", val step: Int = 0, val category: String = "",
)
/** Sus puntos en un negocio (en Cuenta → Mis puntos). */
@Serializable data class CliPoints(val slug: String, val business: String, val points: Long, val pointsMoney: Long, val currency: String)
@Serializable data class CliHome(val favorites: List<PubShopCard>, val recent: List<PubShopCard>, val last: CliOrder? = null)
@Serializable data class CliRepeatReq(val id: Long)
/** Un equipo con la cuenta abierta: [current] es el de esta llamada ("Este equipo"; no se cierra aquí sino con Salir). */
@Serializable data class CliDevice(val id: Long, val name: String, val since: Long, val lastUse: Long, val current: Boolean = false)
@Serializable data class CliDataFav(val slug: String, val name: String)
@Serializable data class CliDataOrder(val business: String, val number: Long, val at: Long, val total: Long, val currency: String, val status: String)
/** "Lo que guardamos de ti": todo lo que guarda la cuenta, para verlo en una página clara (sin la contraseña). */
@Serializable data class CliMyData(
    val name: String, val phone: String, val email: String, val verified: Boolean, val since: Long, val addresses: List<CliAddress>,
    val favorites: List<CliDataFav>, val orders: List<CliDataOrder>, val ordersCount: Int, val devices: List<CliDevice>, val note: String,
)
/** "Repetir pedido": cada producto con su nota, "Si algo no hay" ([ifMissing], vacío = no se sabe) y la nota para el negocio, como la última vez. */
@Serializable data class CliRepeat(
    val slug: String, val items: List<ShopItemReq>, val missing: List<String>, val changed: List<String>, val total: Long, val zone: String = "",
    val ifMissing: String = "", val note: String = "",
)

class Clientes(private val s: VitrinaServer, private val t: Tienda) {
    /** Crear cuentas: pocas por hora desde una misma dirección. */
    private val registerLimit = RateLimiter(5, 3_600_000)
    /** Entrar: por dirección y por correo (no se adivina una contraseña probando). */
    private val loginIpLimit = RateLimiter(10)
    private val loginMailLimit = RateLimiter(10, 15 * 60_000L)
    /** Escribir un código (además, cada código aguanta 5 intentos). */
    private val codeLimit = RateLimiter(10)
    /** Mandar un código por correo: por dirección y por correo. */
    private val mailIpLimit = RateLimiter(3)
    private val mailToLimit = RateLimiter(5, 3_600_000)
    /** Lo demás de la cuenta (Inicio, Mis pedidos, direcciones…). */
    private val apiLimit = RateLimiter(120)
    /** Cerrar la cuenta en otro equipo: pocas veces por minuto por cuenta. */
    private val closeLimit = RateLimiter(10)

    /** Un cliente con su sesión abierta. */
    class Customer(val id: Long, val name: String, val phone: String, val email: String, val verified: Boolean, val hash: String)

    private fun <T> db(block: (Connection) -> T): T = s.control.txOwn(block)

    private val select = "SELECT c.id, c.nombre, c.telefono, c.correo, c.verificado, c.hash_contrasena FROM cliente c"
    private fun row(r: ResultSet) = Customer(r.getLong(1), r.getString(2), r.getString(3), r.getString(4), r.getBoolean(5), r.getString(6))

    private fun byEmail(email: String): Customer? = db { c -> c.q("$select WHERE c.correo = ?", email.trim().lowercase()) { row(it) }.firstOrNull() }
    private fun byId(id: Long): Customer? = db { c -> c.q("$select WHERE c.id = ?", id) { row(it) }.firstOrNull() }

    fun guard(call: ApplicationCall) {
        if (!apiLimit.allow("clientes:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
    }

    private fun limit(l: RateLimiter, key: String, text: String = "Demasiados intentos. Espera un minuto.") {
        if (!l.allow(key)) throw ApiError(HttpStatusCode.TooManyRequests, text)
    }

    // ---------- La sesión ----------

    /** El cliente de la sesión (o null si no entró o la sesión venció). */
    fun session(call: ApplicationCall): Customer? {
        val token = call.bearer()?.takeIf { it.startsWith(TOKEN_PREFIX) && it.length in 20..100 } ?: return null
        val hash = Secure.sha256(token)
        return db { c ->
            val found = c.q("SELECT s.id, c.id, c.nombre, c.telefono, c.correo, c.verificado, c.hash_contrasena FROM cliente_sesion s JOIN cliente c ON c.id = s.cliente_id " +
                "WHERE s.ficha_hash = ? AND s.vence > now()", hash) { it.getLong(1) to Customer(it.getLong(2), it.getString(3), it.getString(4), it.getString(5), it.getBoolean(6), it.getString(7)) }
                .firstOrNull() ?: return@db null
            c.u("UPDATE cliente_sesion SET ultimo_uso = now() WHERE id = ? AND ultimo_uso < now() - interval '1 hour'", found.first)
            found.second
        }
    }

    /** La cuenta por su número (para vincularla con un cliente del negocio; fase 3). */
    fun account(id: Long): Customer? = byId(id)

    fun require(call: ApplicationCall): Customer = session(call) ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra a tu cuenta de Vitrina Pedidos")

    private fun newSession(id: Long, call: ApplicationCall): String {
        val token = TOKEN_PREFIX + Secure.token(32)
        val device = deviceName(call.request.header("User-Agent").orEmpty())
        db { c ->
            c.u("INSERT INTO cliente_sesion(cliente_id, ficha_hash, equipo, vence) VALUES (?, ?, ?, now() + make_interval(days => ?))", id, Secure.sha256(token), device, SESSION_DAYS)
            // Como mucho 10 celulares con la sesión abierta: se cierran las más viejas.
            c.u("DELETE FROM cliente_sesion WHERE cliente_id = ? AND id NOT IN (SELECT id FROM cliente_sesion WHERE cliente_id = ? ORDER BY ultimo_uso DESC LIMIT 10)", id, id)
            c.u("UPDATE cliente SET ultimo_acceso = now() WHERE id = ?", id)
        }
        return token
    }

    private fun sessionOut(id: Long, call: ApplicationCall) = CliSession(newSession(id, call), me(byId(id)!!))

    // ---------- Crear la cuenta, confirmar el correo, entrar y salir ----------

    fun register(call: ApplicationCall, r: CliRegisterReq): CliSession {
        limit(registerLimit, "alta:" + call.ip(), "Se crearon muchas cuentas desde aquí. Espera un rato.")
        if (r.website.isNotBlank()) throw ApiError(HttpStatusCode.BadRequest, "No se pudo crear la cuenta")
        val name = r.name.trim().replace(Regex("\\s+"), " ").take(60)
        if (name.length < 2) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu nombre")
        val phone = r.phone.trim().take(20)
        if (Shop.phoneKey(phone).length < 10) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu teléfono con el código de área (ej.: 809-555-0142)")
        val email = r.email.trim().lowercase()
        if (email.length > 120 || !VitrinaServer.isEmail(email)) throw ApiError(HttpStatusCode.BadRequest, "Escribe un correo válido")
        Secure.passwordProblem(r.password, 8)?.let { throw ApiError(HttpStatusCode.BadRequest, it) }
        val id = db { c ->
            c.q("INSERT INTO cliente(nombre, telefono, telefono_clave, correo, hash_contrasena) VALUES (?, ?, ?, ?, ?) ON CONFLICT (correo) DO NOTHING RETURNING id",
                name, phone, Shop.phoneKey(phone), email, Secure.hashPassword(r.password)) { it.getLong(1) }.firstOrNull()
        } ?: throw ApiError(HttpStatusCode.Conflict, "Ese correo ya tiene una cuenta. Toca Entrar (o “Olvidé mi contraseña”).")
        mailIpLimit.allow("correo:" + call.ip()); mailToLimit.allow("correo:$email")
        sendCode(id, email, name, VERIFY)
        return sessionOut(id, call)
    }

    /** Manda un código de 6 números al correo (solo vale el último de cada tipo; se guarda su huella, nunca el código). */
    private fun sendCode(id: Long, email: String, name: String, kind: String) {
        val code = Secure.digits(6)
        db { c ->
            c.u("UPDATE cliente_codigo SET usado = TRUE WHERE cliente_id = ? AND tipo = ? AND NOT usado", id, kind)
            c.u("INSERT INTO cliente_codigo(cliente_id, tipo, codigo_hash, vence) VALUES (?, ?, ?, now() + make_interval(mins => ?))", id, kind, codeHash(id, kind, code), CODE_MINUTES)
        }
        val first = name.trim().substringBefore(' ')
        if (kind == VERIFY) s.mail.send(email, "Tu código de Vitrina Pedidos: $code",
            "Hola $first:\n\nTu código para confirmar tu correo en Vitrina Pedidos es $code. Vence en $CODE_MINUTES minutos.\n\n" +
                "Si no creaste una cuenta en Vitrina Pedidos, ignora este correo.")
        else s.mail.send(email, "Tu código para cambiar la contraseña: $code",
            "Hola $first:\n\nTu código para cambiar la contraseña de Vitrina Pedidos es $code. Vence en $CODE_MINUTES minutos.\n\n" +
                "Si no lo pediste, ignora este correo: tu contraseña no cambia.")
    }

    private fun codeHash(id: Long, kind: String, code: String) = Secure.sha256("$id:$kind:${code.trim()}")

    /** Comprueba el código (5 intentos como máximo). Devuelve true y lo marca usado si es correcto. */
    private fun useCode(id: Long, kind: String, code: String): Boolean = db { c ->
        val row = c.q("SELECT id, codigo_hash, intentos FROM cliente_codigo WHERE cliente_id = ? AND tipo = ? AND NOT usado AND vence > now() ORDER BY id DESC LIMIT 1 FOR UPDATE", id, kind) {
            Triple(it.getLong(1), it.getString(2), it.getInt(3))
        }.firstOrNull() ?: return@db false
        if (row.third >= 5) return@db false
        if (!Secure.same(row.second, codeHash(id, kind, code))) { c.u("UPDATE cliente_codigo SET intentos = intentos + 1 WHERE id = ?", row.first); return@db false }
        c.u("UPDATE cliente_codigo SET usado = TRUE WHERE id = ?", row.first)
        true
    }

    fun verify(call: ApplicationCall, me: Customer, r: CliCodeReq): CliMe {
        limit(codeLimit, "codigo:" + call.ip())
        if (!me.verified) {
            if (!useCode(me.id, VERIFY, r.code)) throw ApiError(HttpStatusCode.BadRequest, "El código no es correcto o ya venció. Pide otro.")
            db { c -> c.u("UPDATE cliente SET verificado = TRUE, actualizado = now() WHERE id = ?", me.id) }
        }
        return me(byId(me.id)!!)
    }

    fun resend(call: ApplicationCall, me: Customer): Message {
        if (me.verified) return Message(message = "Tu correo ya está confirmado")
        limit(mailIpLimit, "correo:" + call.ip(), "Ya pediste un código. Espera un minuto.")
        limit(mailToLimit, "correo:" + me.email, "Ya pediste varios códigos. Revisa tu correo (también la carpeta de spam) o espera un rato.")
        sendCode(me.id, me.email, me.name, VERIFY)
        return Message(message = "Te mandamos otro código a ${me.email}")
    }

    fun login(call: ApplicationCall, r: CliLoginReq): CliSession {
        val email = r.email.trim().lowercase()
        limit(loginIpLimit, "login:" + call.ip())
        limit(loginMailLimit, "login:$email", "Demasiados intentos con este correo. Espera unos minutos o toca “Olvidé mi contraseña”.")
        val c = byEmail(email)
        // Con o sin cuenta tarda lo mismo (no se sabe qué correos tienen cuenta por el tiempo).
        val ok = Secure.checkPassword(c?.hash ?: DUMMY_HASH, r.password.take(200)) && c != null
        if (!ok) throw ApiError(HttpStatusCode.Unauthorized, "Correo o contraseña incorrectos")
        return sessionOut(c!!.id, call)
    }

    fun logout(call: ApplicationCall) {
        val token = call.bearer() ?: return
        db { c -> c.u("DELETE FROM cliente_sesion WHERE ficha_hash = ?", Secure.sha256(token)) }
    }

    fun forgot(call: ApplicationCall, r: CliEmailReq): Message {
        val email = r.email.trim().lowercase()
        limit(mailIpLimit, "correo:" + call.ip(), "Ya pediste un código. Espera un minuto.")
        limit(mailToLimit, "correo:$email", "Ya pediste varios códigos. Revisa tu correo (también la carpeta de spam) o espera un rato.")
        byEmail(email)?.let { sendCode(it.id, it.email, it.name, RESET) }
        // La misma respuesta exista o no la cuenta.
        return Message(message = "Si el correo tiene una cuenta, te llegó un código de 6 números.")
    }

    /** Cambia la contraseña con el código: cierra las otras sesiones y deja el correo confirmado (llegó el código). */
    fun reset(call: ApplicationCall, r: CliResetReq): CliSession {
        limit(codeLimit, "codigo:" + call.ip())
        Secure.passwordProblem(r.password, 8)?.let { throw ApiError(HttpStatusCode.BadRequest, it) }
        val c = byEmail(r.email)
        if (c == null || !useCode(c.id, RESET, r.code)) throw ApiError(HttpStatusCode.BadRequest, "El código no es correcto o ya venció")
        db { cn ->
            cn.u("UPDATE cliente SET hash_contrasena = ?, verificado = TRUE, actualizado = now() WHERE id = ?", Secure.hashPassword(r.password), c.id)
            cn.u("DELETE FROM cliente_sesion WHERE cliente_id = ?", c.id)
        }
        return sessionOut(c.id, call)
    }

    // ---------- La cuenta: datos, direcciones y favoritos ----------

    fun me(c: Customer): CliMe = db { cn ->
        val addresses = cn.q("SELECT id, etiqueta, direccion, referencia, sector, lat, lng FROM cliente_direccion WHERE cliente_id = ? ORDER BY creado, id", c.id) {
            CliAddress(it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getObject(6)?.let { _ -> it.getDouble(6) }, it.getObject(7)?.let { _ -> it.getDouble(7) })
        }
        val favs = cn.q("SELECT negocio_id FROM cliente_favorito WHERE cliente_id = ? ORDER BY creado DESC", c.id) { it.getLong(1) }
        CliMe(c.id, c.name, c.phone, c.email, c.verified, addresses, favs.mapNotNull { id -> runCatching { t.bizById(id)?.settings?.bookingSlug }.getOrNull()?.takeIf { it.isNotBlank() } })
    }

    fun updateProfile(me: Customer, r: CliProfileReq): CliMe {
        val name = r.name.trim().replace(Regex("\\s+"), " ").take(60)
        if (name.length < 2) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu nombre")
        val phone = r.phone.trim().take(20)
        if (Shop.phoneKey(phone).length < 10) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu teléfono con el código de área (ej.: 809-555-0142)")
        db { c -> c.u("UPDATE cliente SET nombre = ?, telefono = ?, telefono_clave = ?, actualizado = now() WHERE id = ?", name, phone, Shop.phoneKey(phone), me.id) }
        return me(byId(me.id)!!)
    }

    fun saveAddress(me: Customer, a: CliAddress): CliMe {
        val address = a.address.trim().take(200)
        if (address.length < 4) throw ApiError(HttpStatusCode.BadRequest, "Escribe la dirección")
        val label = a.label.trim().take(30).ifBlank { "Casa" }
        val lat = a.lat?.takeIf { it in -90.0..90.0 && a.lng != null && a.lng in -180.0..180.0 }
        val lng = lat?.let { a.lng }
        db { c ->
            if (a.id > 0) {
                if (c.u("UPDATE cliente_direccion SET etiqueta = ?, direccion = ?, referencia = ?, sector = ?, lat = ?, lng = ?, actualizado = now() WHERE id = ? AND cliente_id = ?",
                        label, address, a.reference.trim().take(160), a.zone.trim().take(60), lat, lng, a.id, me.id) == 0) throw ApiError(HttpStatusCode.NotFound, "Esa dirección no existe")
            } else {
                val n = c.q("SELECT COUNT(*) FROM cliente_direccion WHERE cliente_id = ?", me.id) { it.getInt(1) }.first()
                if (n >= MAX_ADDRESSES) throw ApiError(HttpStatusCode.BadRequest, "Ya tienes $MAX_ADDRESSES direcciones guardadas: borra una que no uses")
                c.u("INSERT INTO cliente_direccion(cliente_id, etiqueta, direccion, referencia, sector, lat, lng) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    me.id, label, address, a.reference.trim().take(160), a.zone.trim().take(60), lat, lng)
            }
        }
        return me(me)
    }

    fun deleteAddress(me: Customer, id: Long): CliMe {
        db { c -> c.u("DELETE FROM cliente_direccion WHERE id = ? AND cliente_id = ?", id, me.id) }
        return me(me)
    }

    fun favorite(me: Customer, r: CliFavReq): CliMe {
        val b = t.biz(r.slug, taking = false)
        db { c ->
            if (r.on) c.u("INSERT INTO cliente_favorito(cliente_id, negocio_id) VALUES (?, ?) ON CONFLICT DO NOTHING", me.id, b.id)
            else c.u("DELETE FROM cliente_favorito WHERE cliente_id = ? AND negocio_id = ?", me.id, b.id)
        }
        return me(me)
    }

    // ---------- Inicio, Mis pedidos y repetir ----------

    private class OrderRow(val id: Long, val business: Long, val code: String, val number: Long, val total: Long, val items: Int, val at: Long)

    private fun orderRows(me: Customer, limit: Int): List<OrderRow> = db { c ->
        c.q("SELECT id, negocio_id, codigo, numero, total, articulos, creado FROM cliente_pedido WHERE cliente_id = ? ORDER BY creado DESC, id DESC LIMIT ?", me.id, limit) {
            OrderRow(it.getLong(1), it.getLong(2), it.getString(3), it.getLong(4), it.getLong(5), it.getInt(6), it.getTimestamp(7).time)
        }
    }

    /** Anota en la cuenta el pedido que hizo (para Mis pedidos y Repetir). */
    fun recordOrder(customer: Long, business: Long, code: String, number: Long, total: Long, items: Int) = db { c ->
        c.u("INSERT INTO cliente_pedido(cliente_id, negocio_id, codigo, numero, total, articulos) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (negocio_id, codigo) DO NOTHING",
            customer, business, code, number, total, items)
    }

    /** Cómo va el pedido, leído del negocio (si el negocio ya no existe o lo quitó, no sale). */
    private fun orderOut(r: OrderRow, bizCache: MutableMap<Long, Tienda.Biz?>): CliOrder? {
        val b = bizCache.getOrPut(r.business) { runCatching { t.bizById(r.business) }.getOrNull() } ?: return null
        val o = b.repo.shopOrderByCode(r.code) ?: return null
        val d = b.repo.db.deliveryQueries.byId(o.deliveryId).executeAsOneOrNull()?.takeIf { it.origin == DeliveryOrigin.APP } ?: return null
        val (emoji, text) = when (d.status) {
            DeliveryStatus.NEW -> "⏳" to "Recibido · esperando que lo confirme"
            DeliveryStatus.PREP -> "🧺" to "Preparando"
            DeliveryStatus.OUT -> "🛵" to "En camino"
            DeliveryStatus.DONE -> "✅" to "Entregado"
            DeliveryStatus.BACK -> "↩️" to "No se pudo entregar"
            else -> "❌" to (if (o.rejectReason.isNotBlank()) "No lo pudieron tomar" else "Anulado")
        }
        val slug = b.settings.bookingSlug
        val step = when (d.status) { DeliveryStatus.NEW -> 0; DeliveryStatus.PREP -> 1; DeliveryStatus.OUT -> 2; DeliveryStatus.DONE -> 4; else -> -1 }
        return CliOrder(r.id, slug, b.name, r.code, d.number, d.status, text, emoji, d.total, r.items, r.at, d.status !in DeliveryStatus.open,
            Tienda.shopPath(slug) + "/p/${r.code}", b.settings.currencySymbol, slug.isNotBlank() && t.taking(b),
            t.arriveWindow(b, o, d)?.let { (a, z) -> Tienda.windowText(a, z, short = true) }.orEmpty(), step,
            com.vitrinapos.data.ShopPay.category(b.cfg, b.settings.businessType).orEmpty())
    }

    fun orders(me: Customer): List<CliOrder> {
        val cache = HashMap<Long, Tienda.Biz?>()
        return orderRows(me, MAX_ORDERS).mapNotNull { runCatching { orderOut(it, cache) }.getOrNull() }
    }

    fun home(me: Customer): CliHome {
        val cache = HashMap<Long, Tienda.Biz?>()
        val favIds = db { c -> c.q("SELECT negocio_id FROM cliente_favorito WHERE cliente_id = ? ORDER BY creado DESC", me.id) { it.getLong(1) } }
        val rows = orderRows(me, 60)
        fun card(id: Long, fav: Boolean) = runCatching { cache.getOrPut(id) { t.bizById(id) }?.takeIf { it.settings.bookingSlug.isNotBlank() }?.let { t.card(it, fav) } }.getOrNull()
        val favorites = favIds.mapNotNull { card(it, true) }
        val recent = rows.map { it.business }.distinct().filter { it !in favIds }.take(10).mapNotNull { card(it, false) }
        // "Repetir tu último pedido": el último entregado (o el último, si ninguno se ha entregado).
        val outs = rows.take(10).mapNotNull { runCatching { orderOut(it, cache) }.getOrNull() }
        val last = outs.firstOrNull { it.status == DeliveryStatus.DONE && it.canRepeat } ?: outs.firstOrNull { it.canRepeat }
        return CliHome(favorites, recent, last)
    }

    /**
     * "Mis puntos": sus puntos en los negocios donde es cliente (sus favoritos y donde ha pedido, con la cuenta vinculada y
     * los puntos encendidos). Solo los que tienen puntos.
     */
    fun points(me: Customer): List<CliPoints> {
        val favIds = db { c -> c.q("SELECT negocio_id FROM cliente_favorito WHERE cliente_id = ? ORDER BY creado DESC", me.id) { it.getLong(1) } }
        val ids = (orderRows(me, 60).map { it.business } + favIds).distinct().take(8)
        return ids.mapNotNull { id ->
            runCatching {
                val b = t.bizById(id)?.takeIf { it.settings.bookingSlug.isNotBlank() } ?: return@runCatching null
                val m = t.pagos.mine(b, me)
                if (m.linked && m.pointsOn && m.points > 0) CliPoints(b.settings.bookingSlug, b.name, m.points, m.pointsMoney, b.settings.currencySymbol) else null
            }.getOrNull()
        }.sortedByDescending { it.points }
    }

    /** Las tarjetas de los negocios que visitó en este celular (sin cuenta también). */
    fun cards(slugs: List<String>, me: Customer?): List<PubShopCard> {
        val favs = me?.let { me(it).favorites }.orEmpty().toSet()
        return slugs.map { it.trim().lowercase() }.filter { SLUG.matches(it) }.distinct().take(12).mapNotNull { slug ->
            runCatching { t.biz(slug, taking = false) }.getOrNull()?.let { t.card(it, slug in favs) }
        }
    }

    /**
     * "Repetir pedido": las mismas cosas con los precios y la existencia de hoy (calculado como la caja). Lo que ya no hay
     * se dice; lo que cambió de precio también. La nota de cada producto, "Si algo no hay" y la nota para el negocio
     * vuelven como la última vez.
     */
    fun repeat(me: Customer, r: CliRepeatReq): CliRepeat {
        val row = db { c ->
            c.q("SELECT id, negocio_id, codigo, numero, total, articulos, creado FROM cliente_pedido WHERE id = ? AND cliente_id = ?", r.id, me.id) {
                OrderRow(it.getLong(1), it.getLong(2), it.getString(3), it.getLong(4), it.getLong(5), it.getInt(6), it.getTimestamp(7).time)
            }.firstOrNull()
        } ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val b = t.bizById(row.business)?.takeIf { it.settings.bookingSlug.isNotBlank() && t.taking(it) }
            ?: throw ApiError(HttpStatusCode.Gone, "Ese negocio no está recibiendo pedidos por la app ahora")
        val o = b.repo.shopOrderByCode(row.code) ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val d = b.repo.db.deliveryQueries.byId(o.deliveryId).executeAsOneOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pedido")
        val old = repeatItems(d.lines())
        val q = t.quoteOut(b, old.items, d.zone)
        val sym = b.settings.currencySymbol
        val changed = q.lines.mapNotNull { l ->
            val before = old.prices[l.id] ?: return@mapNotNull null
            if (l.weighed || before == l.price) null else "${l.name}: antes ${Money.whole(before, sym)}, ahora ${Money.whole(l.price, sym)}"
        }
        return CliRepeat(b.settings.bookingSlug, q.lines.map { ShopItemReq(it.id, it.qty, it.note) }, (old.noProduct + q.missing).distinct(), changed, q.total, q.zone,
            o.ifMissing.takeIf { it in Shop.ifMissingAll }.orEmpty(), d.note.trim().take(300))
    }

    // ---------- Privacidad: "Lo que guardamos de ti", cerrar otros equipos y borrar mi cuenta (Ley 172-13) ----------
    // El derecho de acceso: el cliente ve en una página clara todo lo que guarda su cuenta (y la guarda en PDF desde el
    // navegador). Antes era un archivo JSON que un cliente normal no podía leer.

    /** El número de la sesión de esta llamada (para marcar "Este equipo" y no cerrarlo por error). */
    private fun currentSessionId(call: ApplicationCall, me: Customer): Long? {
        val token = call.bearer() ?: return null
        return db { c -> c.q("SELECT id FROM cliente_sesion WHERE ficha_hash = ? AND cliente_id = ?", Secure.sha256(token), me.id) { it.getLong(1) }.firstOrNull() }
    }

    /** Los equipos con la cuenta abierta (las sesiones vigentes), el de ahora primero. */
    fun devices(call: ApplicationCall, me: Customer): List<CliDevice> {
        val cur = currentSessionId(call, me)
        val now = System.currentTimeMillis()
        return db { c ->
            c.q("SELECT id, equipo, creado, ultimo_uso FROM cliente_sesion WHERE cliente_id = ? AND vence > now() ORDER BY ultimo_uso DESC, id DESC", me.id) {
                val id = it.getLong(1)
                CliDevice(id, it.getString(2).ifBlank { "Otro equipo" }, it.getTimestamp(3).time, if (id == cur) now else it.getTimestamp(4).time, id == cur)
            }
        }.sortedByDescending { it.current }
    }

    fun myData(call: ApplicationCall, me: Customer): CliMyData {
        val m = me(me)
        val (created, count) = db { c ->
            c.q("SELECT creado FROM cliente WHERE id = ?", me.id) { it.getTimestamp(1).time }.first() to
                c.q("SELECT COUNT(*) FROM cliente_pedido WHERE cliente_id = ?", me.id) { it.getInt(1) }.first()
        }
        val cache = HashMap<Long, Tienda.Biz?>()
        fun biz(id: Long) = cache.getOrPut(id) { runCatching { t.bizById(id) }.getOrNull() }
        val favIds = db { c -> c.q("SELECT negocio_id FROM cliente_favorito WHERE cliente_id = ? ORDER BY creado DESC", me.id) { it.getLong(1) } }
        val favorites = favIds.mapNotNull { id -> biz(id)?.let { CliDataFav(it.settings.bookingSlug, it.name) } }
        val orders = orderRows(me, MAX_DATA_ORDERS).map { r ->
            val o = runCatching { orderOut(r, cache) }.getOrNull()
            CliDataOrder(o?.business ?: cache[r.business]?.name ?: "Negocio que ya no está", o?.number ?: r.number, r.at, o?.total ?: r.total, o?.currency ?: "RD$", o?.statusText.orEmpty())
        }
        return CliMyData(m.name, m.phone, m.email, m.verified, created, m.addresses, favorites, orders, count, devices(call, me), NOTE)
    }

    /** Cierra la cuenta en OTRO equipo suyo (nunca el de ahora, que se cierra con "Salir"; nunca uno de otra cuenta). */
    fun closeDevice(call: ApplicationCall, me: Customer, id: Long): List<CliDevice> {
        limit(closeLimit, "equipo:${me.id}")
        if (id == currentSessionId(call, me)) throw ApiError(HttpStatusCode.BadRequest, "Este es el equipo que estás usando. Para cerrarlo toca “Salir de mi cuenta”.")
        val n = db { c -> c.u("DELETE FROM cliente_sesion WHERE id = ? AND cliente_id = ?", id, me.id) }
        if (n == 0) throw ApiError(HttpStatusCode.NotFound, "Ese equipo ya no tiene tu cuenta abierta")
        return devices(call, me)
    }

    /** Borra la cuenta: sus datos, direcciones, favoritos, sesiones y la lista de sus pedidos. Pide la contraseña. */
    fun delete(call: ApplicationCall, me: Customer, r: CliPasswordReq) {
        limit(loginIpLimit, "login:" + call.ip())
        if (!Secure.checkPassword(me.hash, r.password.take(200))) throw ApiError(HttpStatusCode.Unauthorized, "La contraseña no es correcta")
        db { c -> c.u("DELETE FROM cliente WHERE id = ?", me.id) }
    }

    companion object {
        const val TOKEN_PREFIX = "vp_"
        const val SESSION_DAYS = 120
        const val CODE_MINUTES = 30
        const val VERIFY = "verificar"
        const val RESET = "restablecer"
        const val MAX_ADDRESSES = 10
        const val MAX_ORDERS = 50
        /** En "Lo que guardamos de ti" (y su PDF) la lista de pedidos llega hasta aquí; el total se cuenta aparte. */
        const val MAX_DATA_ORDERS = 300
        const val NOTE = "Los pedidos que le hiciste a un negocio también los guarda ese negocio (tu nombre, teléfono, dirección y lo que pediste) para prepararlos y para su contabilidad. Para verlos, corregirlos o borrarlos, escríbele a ese negocio."
        private val SLUG = Regex("[a-z0-9-]{1,60}")
        private val DUMMY_HASH by lazy { Secure.hashPassword("no-existe-123") }

        /** "Android · Chrome", "iPhone · Safari" (para "Equipos con tu cuenta abierta" en Lo que guardamos de ti). */
        fun deviceName(ua: String): String {
            val os = when { "iPhone" in ua || "iPad" in ua -> "iPhone"; "Android" in ua -> "Android"; "Windows" in ua -> "Windows"; "Mac" in ua -> "Mac"; else -> "Otro" }
            val br = when { "SamsungBrowser" in ua -> "Samsung"; "Edg/" in ua -> "Edge"; "Chrome" in ua || "CriOS" in ua -> "Chrome"; "Firefox" in ua -> "Firefox"; "Safari" in ua -> "Safari"; else -> "" }
            return listOf(os, br).filter { it.isNotEmpty() }.joinToString(" · ")
        }

        /** El tipo de negocio en palabras para la tarjeta ("Colmado", "Supermercado"…). */
        fun kindLabel(type: String): String = when (type) {
            "COLMADO" -> "Colmado"; "SUPER" -> "Supermercado"; "HARDWARE" -> "Ferretería"; "PHARMACY" -> "Farmacia"; "PHONES" -> "Celulares y accesorios"
            "CLOTHES" -> "Ropa y calzado"; "REPAIR" -> "Taller"; else -> ""
        }

        /** Cuántos artículos lleva (lo que se pesa cuenta uno), como el carrito de la página. */
        fun articles(lines: List<CartLine>, weigh: Set<Int>): Int =
            lines.withIndex().sumOf { (i, l) -> if (i in weigh || l.qty % 1.0 != 0.0) 1 else l.qty.toInt().coerceAtLeast(1) }

        class Old(val items: List<ShopItemReq>, val prices: Map<Long, Long>, val noProduct: List<String>)

        /**
         * Lo de un pedido de antes para pedirlo otra vez: cada producto una vez con su cantidad, su nota para la tienda (si la
         * promoción lo partió en dos líneas, las notas se juntan como en el carrito) y lo que pagó por unidad.
         */
        fun repeatItems(lines: List<CartLine>): Old {
            val qty = LinkedHashMap<Long, Double>()
            val amount = HashMap<Long, Long>()
            val notes = HashMap<Long, String>()
            val noProduct = ArrayList<String>()
            lines.forEach { l ->
                val id = l.productId ?: run { noProduct += l.name; return@forEach }
                qty[id] = (qty[id] ?: 0.0) + l.qty
                amount[id] = (amount[id] ?: 0L) + Math.round(l.qty * l.price)
                val n = Shop.cleanNote(l.note)
                if (n.isNotEmpty()) notes[id] = Shop.cleanNote(listOfNotNull(notes[id], n).distinct().joinToString(", "))
            }
            return Old(qty.map { (id, q) -> ShopItemReq(id, Math.round(q * 1000) / 1000.0, notes[id].orEmpty()) },
                qty.mapValues { (id, q) -> if (q > 0) Math.round(amount.getValue(id) / q) else 0L }, noProduct)
        }
    }
}

/** Las rutas de las cuentas (dentro de /v1). */
fun Route.clientesApi(cl: Clientes) {
    suspend fun ApplicationCall.noStore() = response.headers.append("Cache-Control", "no-store")
    post("/clientes/registro") { cl.guard(call); call.noStore(); call.respond(HttpStatusCode.Created, cl.register(call, call.receive())) }
    post("/clientes/entrar") { cl.guard(call); call.noStore(); call.respond(cl.login(call, call.receive())) }
    post("/clientes/salir") { cl.guard(call); cl.logout(call); call.respond(Message(message = "Saliste de tu cuenta")) }
    post("/clientes/olvide") { cl.guard(call); call.respond(cl.forgot(call, call.receive())) }
    post("/clientes/restablecer") { cl.guard(call); call.noStore(); call.respond(cl.reset(call, call.receive())) }
    post("/clientes/verificar") { cl.guard(call); val me = cl.require(call); call.respond(cl.verify(call, me, call.receive())) }
    post("/clientes/verificar/otro") { cl.guard(call); val me = cl.require(call); call.respond(cl.resend(call, me)) }
    get("/clientes/yo") { cl.guard(call); call.noStore(); call.respond(cl.me(cl.require(call))) }
    post("/clientes/yo") { cl.guard(call); val me = cl.require(call); call.respond(cl.updateProfile(me, call.receive())) }
    post("/clientes/direcciones") { cl.guard(call); val me = cl.require(call); call.respond(cl.saveAddress(me, call.receive())) }
    delete("/clientes/direcciones/{id}") { cl.guard(call); val me = cl.require(call); call.respond(cl.deleteAddress(me, call.parameters["id"]!!.toLong())) }
    post("/clientes/favoritos") { cl.guard(call); val me = cl.require(call); call.respond(cl.favorite(me, call.receive())) }
    get("/clientes/inicio") { cl.guard(call); call.noStore(); call.respond(cl.home(cl.require(call))) }
    get("/clientes/negocios") {
        cl.guard(call); call.noStore()
        call.respond(cl.cards(call.request.queryParameters["enlaces"].orEmpty().split(','), cl.session(call)))
    }
    get("/clientes/pedidos") { cl.guard(call); call.noStore(); call.respond(cl.orders(cl.require(call))) }
    get("/clientes/puntos") { cl.guard(call); call.noStore(); call.respond(cl.points(cl.require(call))) }
    post("/clientes/repetir") { cl.guard(call); val me = cl.require(call); call.respond(cl.repeat(me, call.receive())) }
    get("/clientes/mis-datos") { cl.guard(call); call.noStore(); val me = cl.require(call); call.respond(cl.myData(call, me)) }
    get("/clientes/equipos") { cl.guard(call); call.noStore(); val me = cl.require(call); call.respond(cl.devices(call, me)) }
    delete("/clientes/equipos/{id}") {
        cl.guard(call); val me = cl.require(call)
        val id = call.parameters["id"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "Ese equipo ya no tiene tu cuenta abierta")
        call.respond(cl.closeDevice(call, me, id))
    }
    post("/clientes/borrar") { cl.guard(call); val me = cl.require(call); cl.delete(call, me, call.receive()); call.respond(Message(message = "Tu cuenta se borró")) }
}
