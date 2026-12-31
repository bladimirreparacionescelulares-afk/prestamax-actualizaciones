package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.LoginDevice
import com.vitrinapos.net.LoginDevicesRequest
import com.vitrinapos.net.Message
import com.vitrinapos.net.PlanPayRequest
import com.vitrinapos.net.RemoveLoginDeviceRequest
import com.vitrinapos.net.TransferRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.host
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable

/*
 * "Mi cuenta" en la página de Vitrina (maqueta aprobada): el dueño entra con el mismo correo y contraseña de la app para
 * manejar su cuenta: plan y pagos, recibos, equipos, usuarios, sus negocios, exportar sus datos, los datos para sus
 * recibos y su contraseña. No es para vender ni para ver el detalle de las ventas (solo totales: lo vendido en 30 días
 * de cada negocio y la última venta de cada usuario). Las páginas están en resources/cuenta/.
 *
 * La sesión es una cookie HttpOnly, SameSite=Strict (y Secure fuera de esta máquina) con una ficha firmada con el mismo
 * secreto de siempre pero de otro tipo ("cuenta"): no sirve como ficha de equipo ni de dueño en /v1. Vence a los 30
 * minutos sin uso (cada pedido la renueva) y a las 12 horas en todo caso; deja de valer si la contraseña cambia (en la
 * app, con el código del correo o aquí) o al tocar "Cerrar Mi cuenta en todos los navegadores".
 * Todo lo que cambia algo es POST y lleva además la cabecera X-Mi-Cuenta (otra página no la puede poner: contra CSRF).
 * Cada pedido revisa en el servidor que el negocio pedido sea de esa cuenta: nunca se confía en lo que mande la página.
 */

internal object CuentaSesion {
    const val COOKIE = "vp_cuenta"
    const val HEADER = "X-Mi-Cuenta"
    /** Sin usarla este rato, la sesión se cierra sola. */
    const val IDLE = 30 * 60_000L
    /** Lo más que dura una sesión aunque se use (después se entra de nuevo). */
    const val MAX = 12 * 60 * 60_000L
    const val CLOSED = "Tu sesión de Mi cuenta se cerró. Entra de nuevo."
    const val NOT_OWNER = "Esta cuenta no administra ningún negocio: para vender, usa la app"
    const val NOT_YOURS = "Ese negocio no es de esta cuenta"

    /** Una huella corta de la contraseña guardada: si la contraseña cambia, las sesiones de antes dejan de valer. */
    fun print(hash: String) = Secure.sha256("mi-cuenta|$hash").take(16)
}

/** La cuenta que entró en Mi cuenta (ya revisada contra la base). */
internal data class CuentaCtx(val id: Long, val email: String, val name: String, val since: Long, val gen: Int, val print: String)

// ---------- Lo que se manda a la página ----------

@Serializable data class CuentaEntrar(val email: String = "", val password: String = "")
@Serializable data class CuentaNegocio(val id: Long, val name: String, val type: String, val initials: String, val logo: Boolean, val plan: String, val state: String)
@Serializable data class CuentaYo(val name: String, val email: String, val businesses: List<CuentaNegocio>, val support: String = "", val latest: String = "")
/** Un equipo con acceso. [user]: de quién es el celular personal de un empleado; [outdated]: tiene una versión más vieja que la publicada. */
@Serializable data class CuentaEquipo(
    val id: String, val name: String, val platform: String, val version: String, val lastUse: Long?, val created: Long, val personal: Boolean,
    val user: String = "", val outdated: Boolean = false,
)
/**
 * Un usuario del negocio. En Usuarios y accesos (lista completa) además: si sigue activo, cómo entra ([access]: dueño,
 * correo, invitado, pin, sin-app o sin-acceso), su puesto y teléfono (los mismos que el dueño ve en la app), desde cuándo
 * está, su última venta y cuántas lleva este mes, y desde cuándo no tiene acceso (de la actividad, si se sabe).
 */
@Serializable data class CuentaUsuario(
    val id: Long, val name: String, val role: String, val entersApp: Boolean, val email: String, val owner: Boolean, val canRemove: Boolean, val why: String = "",
    val active: Boolean = true, val access: String = "", val jobTitle: String = "", val phone: String = "", val since: Long = 0,
    val lastSale: Long? = null, val salesMonth: Int = 0, val offSince: Long? = null,
)
@Serializable data class CuentaResumen(
    val business: CuentaNegocio, val planName: String, val state: String, val until: Long?, val trial: Boolean, val monthly: Long,
    val maxDevices: Int, val devices: List<CuentaEquipo>, val maxUsers: Int, val users: List<CuentaUsuario>,
    val lastPayment: com.vitrinapos.net.PaymentInfo? = null, val pending: Int = 0, val latest: String = "", val suspendedReason: String = "",
    /** Primeros pasos: ya puso los datos para sus facturas. Y el nombre del plan del último pago (para su recibo de ejemplo). */
    val billingDone: Boolean = false, val lastPaymentPlan: String = "",
)
@Serializable data class CuentaPlan(
    val id: String, val name: String, val description: String, val monthly: Long, val yearly: Long, val maxDevices: Int, val maxUsers: Int,
    val maxBranches: Int, val modules: List<String>, val mine: Boolean, val recommended: Boolean,
)
@Serializable data class CuentaPlanes(val current: String, val currentName: String, val until: Long?, val plans: List<CuentaPlan>)
/** Los pagos del plan, con el nombre de cada plan y hasta cuándo está pagado (sin la gracia). */
@Serializable data class CuentaPagos(val payments: List<com.vitrinapos.net.PaymentInfo>, val planNames: Map<String, String> = emptyMap(), val paidUntil: Long? = null)
/** Exportar mis datos: cuántos registros lleva cada hoja del Excel. */
@Serializable data class CuentaConteos(val products: Long = 0, val clients: Long = 0, val sales: Long = 0)
/** La tarjeta de cada negocio en Mis negocios: tipo, hasta cuándo, equipos, usuarios que entran, ventas de 30 días y último uso. */
@Serializable data class CuentaNegocioDatos(
    val id: Long, val typeName: String, val until: Long?, val devices: Int, val maxDevices: Int, val users: Int, val sales30: Long, val lastUse: Long?,
)
@Serializable data class CuentaFacturas(val name: String = "", val rnc: String = "", val note: String = "")
@Serializable data class CuentaQuitarEquipo(val id: String = "")
@Serializable data class CuentaQuitarUsuario(val id: Long = 0)
@Serializable data class CuentaAuto(val on: Boolean = false)
@Serializable data class CuentaClave(val current: String = "", val password: String = "")
@Serializable data class CuentaIr(val url: String)

// ---------- Equipos: lo mismo en la app, en Mi cuenta y al entrar ----------

private val removeLock = Any()

/**
 * Quita un equipo del negocio: deja de entrar, deja libre su lugar en el plan, se anota en la actividad y los números
 * e-NCF que tenía reservados y no usó se anulan ante la DGII (2.7c). Es lo que hace "Cerrar sesión de la cuenta" en el
 * equipo, "Quitar" en Más → Equipos, "Quitar" en Mi cuenta y "Quitar un equipo" al entrar en uno nuevo.
 * Devuelve false si el equipo no es de ese negocio. Si ya estaba quitado (dos clics), no se anota otra vez.
 */
fun VitrinaServer.removeDevice(businessId: Long, deviceId: String, action: String, detail: String, actor: String = "Dueño", where: String = "Nube"): Boolean {
    synchronized(removeLock) {
        val d = control.devices(businessId).firstOrNull { it.id == deviceId } ?: return false
        if (d.revoked) return true
        control.revokeDevice(businessId, deviceId)
    }
    val repo = tenants.repo(businessId)
    repo.applyLocal(Op.LogEvent(action, detail), actor, where)
    runCatching { repo.applyLocal(Op.ReleaseFiscalBlocks(deviceId), actor, where) }
    fiscalPoke(businessId)
    return true
}

/**
 * "Quitar un equipo" en la pantalla de entrar de la app (frame C): el plan ya tiene todos sus equipos y el dueño, con su
 * correo y contraseña ya escritos, quita uno viejo para entrar en este. Solo la cuenta dueña de ese negocio; un empleado
 * no (se le pide que hable con el dueño). Mismo límite de intentos que entrar.
 */
fun Route.sesionEquiposRoutes(s: VitrinaServer, loginLimit: RateLimiter) {
    val datos = CuentaDatos(s)
    fun ownerBusiness(email: String, password: String, businessId: Long?): Long {
        val acc = s.checkOwner(email, password)
        val (biz, member) = s.accessibleBusiness(acc, businessId)
        if (member != null) throw ApiError(HttpStatusCode.Forbidden, "Pídele al dueño del negocio que quite uno")
        return biz.id
    }
    post("/sesion/equipos") {
        val r = call.receive<LoginDevicesRequest>()
        if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
        val biz = ownerBusiness(r.email, r.password, r.businessId)
        call.respond(datos.devices(biz).map { LoginDevice(it.id, it.name, it.platform, it.version, it.lastUse ?: it.created) })
    }
    post("/sesion/equipos/quitar") {
        val r = call.receive<RemoveLoginDeviceRequest>()
        if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
        val biz = ownerBusiness(r.email, r.password, r.businessId)
        val d = datos.devices(biz).firstOrNull { it.id == r.deviceId } ?: throw ApiError(HttpStatusCode.NotFound, "Ese equipo ya no está en el negocio")
        val newOne = r.deviceName.trim().take(60).ifBlank { "otro equipo" }
        s.removeDevice(biz, d.id, "Quitó un equipo para entrar en otro", "${d.name} → $newOne", where = newOne)
        call.respond(Message(message = "Listo: ${d.name} ya no entra"))
    }
}

// ---------- La sesión ----------

private fun ApplicationCall.localHost(): Boolean {
    val h = request.host()
    return h == "localhost" || h.startsWith("127.") || h == "0.0.0.0"
}

private fun ApplicationCall.setSession(value: String, maxAgeS: Long) {
    // Secure en todos lados menos en esta máquina (las pruebas van por http://127.0.0.1).
    val secure = if (localHost()) "" else "; Secure"
    response.headers.append(HttpHeaders.SetCookie, "${CuentaSesion.COOKIE}=$value; Path=/cuenta; Max-Age=$maxAgeS; HttpOnly; SameSite=Strict$secure")
}

internal fun VitrinaServer.startSession(call: ApplicationCall, accountId: Long, gen: Int, print: String, since: Long = System.currentTimeMillis()) {
    val now = System.currentTimeMillis()
    val exp = minOf(now + CuentaSesion.IDLE, since + CuentaSesion.MAX)
    val token = Secure.sign(config.tokenSecret, Claims("cuenta", 0, device = "$gen.$since.$print", account = accountId, exp = exp))
    call.setSession(token, ((exp - now) / 1000).coerceAtLeast(1))
}

private fun ApplicationCall.endSession() = setSession("", 0)

/** La cuenta de la cookie, revisada contra la base (sigue existiendo, misma contraseña, no se cerraron sus sesiones), o null. */
internal fun VitrinaServer.cuentaOf(call: ApplicationCall, datos: CuentaDatos, now: Long = System.currentTimeMillis()): CuentaCtx? {
    val raw = call.request.cookies[CuentaSesion.COOKIE]?.takeIf { it.isNotBlank() } ?: return null
    val c = Secure.verify(config.tokenSecret, raw, now)?.takeIf { it.kind == "cuenta" && it.account > 0 } ?: return null
    val parts = c.device.split('.')
    if (parts.size != 3) return null
    val gen = parts[0].toIntOrNull() ?: return null
    val since = parts[1].toLongOrNull() ?: return null
    if (now - since > CuentaSesion.MAX) return null
    val row = datos.account(c.account) ?: return null
    if (row.gen != gen || !Secure.same(parts[2], CuentaSesion.print(row.hash))) return null
    return CuentaCtx(row.id, row.email, row.name, since, row.gen, parts[2])
}

// ---------- Las rutas ----------

fun Route.cuentaRoutes(s: VitrinaServer, loginLimit: RateLimiter) {
    val datos = CuentaDatos(s)
    // Exportar lee toda la base del negocio: pocos a la vez en el servidor y pocos seguidos por cuenta.
    val exports = java.util.concurrent.Semaphore(2)
    val exportLimit = RateLimiter(3, 10 * 60_000L)
    val passLimit = RateLimiter(5)

    get("/cuenta") { call.cuentaPage() }
    get("/cuenta/") { call.cuentaPage() }
    get("/cuenta/a/{archivo}") {
        val name = call.parameters["archivo"].orEmpty()
        val type = when (name) { "cuenta.css" -> ContentType.Text.CSS; "cuenta.js" -> ContentType.Application.JavaScript; else -> null }
            ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        val bytes = CuentaDatos::class.java.getResource("/cuenta/$name")?.readBytes() ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.response.headers.append("Cache-Control", "public, max-age=3600")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondBytes(bytes, type)
    }

    /**
     * La cuenta que entró. Lo que cambia algo ([write]) además debe traer la cabecera propia y, si el navegador dice de
     * dónde viene, venir de esta misma página. Renueva la cookie (30 minutos más desde ahora), salvo [renew] = false
     * (lo que pone otra cookie o la borra: así va una sola en la respuesta).
     */
    fun ApplicationCall.me(write: Boolean = request.httpMethod == HttpMethod.Post, renew: Boolean = true): CuentaCtx {
        response.headers.append("Cache-Control", "no-store")
        if (write) {
            if (request.header(CuentaSesion.HEADER) != "1") throw ApiError(HttpStatusCode.Forbidden, "Pedido no válido")
            request.header(HttpHeaders.Origin)?.let { o ->
                val host = runCatching { java.net.URI(o).host }.getOrNull()
                if (host == null || !host.equals(request.host(), ignoreCase = true)) throw ApiError(HttpStatusCode.Forbidden, "Pedido no válido")
            }
        }
        val me = s.cuentaOf(this, datos) ?: run { endSession(); throw ApiError(HttpStatusCode.Unauthorized, CuentaSesion.CLOSED) }
        // Una cuenta que ya no es dueña de ningún negocio (lo borraron) tampoco sigue.
        if (s.control.businessesOf(me.id).isEmpty()) { endSession(); throw ApiError(HttpStatusCode.Forbidden, CuentaSesion.NOT_OWNER) }
        if (renew) s.startSession(this, me.id, me.gen, me.print, me.since)
        return me
    }

    /** El negocio pedido, solo si es de esta cuenta (si no, como si no existiera). */
    fun own(me: CuentaCtx, id: Long?): com.vitrinapos.server.Business =
        s.control.businessesOf(me.id).firstOrNull { it.id == id } ?: throw ApiError(HttpStatusCode.NotFound, CuentaSesion.NOT_YOURS)

    fun ApplicationCall.biz(me: CuentaCtx) = own(me, parameters["negocio"]?.toLongOrNull())

    route("/cuenta/api") {
        post("/entrar") {
            call.response.headers.append("Cache-Control", "no-store")
            if (call.request.header(CuentaSesion.HEADER) != "1") throw ApiError(HttpStatusCode.Forbidden, "Pedido no válido")
            val r = runCatching { call.receive<CuentaEntrar>() }.getOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Escribe tu correo y tu contraseña")
            if (r.email.isBlank() || r.password.isEmpty()) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu correo y tu contraseña")
            if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
            val acc = s.checkOwner(r.email, r.password)
            if (s.control.businessesOf(acc.id).isEmpty()) throw ApiError(HttpStatusCode.Forbidden, CuentaSesion.NOT_OWNER)
            val row = datos.account(acc.id) ?: throw ApiError(HttpStatusCode.Unauthorized, "Correo o contraseña incorrectos")
            s.startSession(call, row.id, row.gen, CuentaSesion.print(row.hash))
            call.respond(datos.me(row.id, row.email, row.name))
        }
        get("/yo") {
            val me = call.me()
            call.respond(datos.me(me.id, me.email, me.name))
        }
        post("/salir") {
            call.response.headers.append("Cache-Control", "no-store")
            call.endSession()
            call.respond(Message(message = "Sesión cerrada"))
        }
        // "Cerrar Mi cuenta en todos los navegadores": las sesiones web de esta cuenta dejan de valer (los equipos no se tocan).
        post("/salir-todos") {
            val me = call.me(renew = false)
            datos.closeAll(me.id)
            call.endSession()
            call.respond(Message(message = "Listo: Mi cuenta se cerró en todos los navegadores"))
        }
        post("/contrasena") {
            val me = call.me(renew = false)
            val r = call.receive<CuentaClave>()
            if (!passLimit.allow("clave:" + me.id) || !loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
            val acc = try { s.checkOwner(me.email, r.current) } catch (e: ApiError) {
                if (e.status == HttpStatusCode.Unauthorized) throw ApiError(HttpStatusCode.BadRequest, "La contraseña actual no es correcta") else throw e
            }
            Secure.passwordProblem(r.password)?.let { throw ApiError(HttpStatusCode.BadRequest, it) }
            val hash = Secure.hashPassword(r.password)
            s.control.setPassword(acc.id, hash, false)
            // Las otras sesiones web se cierran (la huella de la contraseña cambió); esta sigue con la nueva.
            s.startSession(call, me.id, me.gen, CuentaSesion.print(hash))
            call.respond(Message(message = "Contraseña cambiada. En tus equipos no cambia nada; la próxima vez que entres en uno nuevo, usa la nueva."))
        }

        get("/negocio/{negocio}/resumen") { val me = call.me(); call.respond(datos.summary(call.biz(me))) }
        get("/negocio/{negocio}/logo") {
            val me = call.me()
            val f = datos.logo(call.biz(me).id) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "Sin logo"))
            call.response.headers.append("X-Content-Type-Options", "nosniff")
            call.respondFile(f)
        }

        // ---------- Plan y pagar (lo mismo que Pagar el plan en la app: Billing) ----------
        get("/negocio/{negocio}/cobro") { val me = call.me(); call.respond(s.billing.view(call.biz(me).id)) }
        post("/negocio/{negocio}/pagar") {
            val me = call.me()
            val b = call.biz(me)
            val r = call.receive<PlanPayRequest>()
            call.respond(CuentaIr(s.billing.startOnline(b.id, r.months, r.method, call.siteOrigin()).url))
        }
        post("/negocio/{negocio}/transferencia") {
            val me = call.me()
            val b = call.biz(me)
            if (call.request.header("Content-Length")?.toLongOrNull()?.let { it > 12L * 1024 * 1024 } == true) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 8 MB)")
            val r = call.receive<TransferRequest>()
            // Dos clics (o volver a enviar sin querer): un comprobante igual de hace un momento no se manda otra vez.
            val now = System.currentTimeMillis()
            if (s.control.paymentsOf(b.id, 5).any { it.state == "pendiente" && it.method == "transferencia" && it.months == r.months && now - it.at < 120_000 })
                throw ApiError(HttpStatusCode.Conflict, "Ya enviaste ese comprobante hace un momento: lo revisamos y te avisamos por correo")
            val bytes = runCatching { java.util.Base64.getDecoder().decode(r.image) }.getOrElse { throw ApiError(HttpStatusCode.BadRequest, "No se pudo leer la foto") }
            call.respond(s.billing.transfer(b.id, r.months, r.reference.take(60), bytes))
        }
        post("/negocio/{negocio}/auto") {
            val me = call.me()
            val b = call.biz(me)
            s.autoRenew.switch(b.id, call.receive<CuentaAuto>().on)
            call.respond(s.billing.view(b.id))
        }
        post("/negocio/{negocio}/tarjeta/quitar") {
            val me = call.me()
            val b = call.biz(me)
            s.autoRenew.remove(b.id)
            call.respond(s.billing.view(b.id))
        }
        post("/negocio/{negocio}/tarjeta") {
            val me = call.me()
            call.respond(CuentaIr(s.billing.startCardChange(call.biz(me).id, call.siteOrigin()).url))
        }
        // Cambiar de plan: la misma lógica de la app (PlanChange.kt: subir con descuento, bajar programado, prueba gratis).
        get("/negocio/{negocio}/planes") { val me = call.me(); call.respond(datos.plans(call.biz(me))) }
        get("/negocio/{negocio}/cambio") { val me = call.me(); call.respond(s.planChanges.view(call.biz(me).id)) }
        post("/negocio/{negocio}/cambio") {
            val me = call.me()
            val b = call.biz(me)
            if (call.request.header("Content-Length")?.toLongOrNull()?.let { it > 12L * 1024 * 1024 } == true) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 8 MB)")
            val r = call.receive<com.vitrinapos.net.PlanChangeRequest>()
            val image = r.image.takeIf { it.isNotBlank() }?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrElse { throw ApiError(HttpStatusCode.BadRequest, "No se pudo leer la foto") } }
            if (r.method == "transferencia" && image == null) throw ApiError(HttpStatusCode.BadRequest, "Sube la foto del comprobante")
            call.respond(s.planChanges.change(b.id, r.plan, r.months, r.method, call.siteOrigin(), r.reference.take(60), image))
        }
        post("/negocio/{negocio}/cambio/cancelar") {
            val me = call.me()
            val b = call.biz(me)
            s.planChanges.cancelScheduled(b.id)
            call.respond(s.planChanges.view(b.id))
        }
        get("/negocio/{negocio}/pagos") { val me = call.me(); call.respond(datos.payments(call.biz(me))) }

        // ---------- Equipos ----------
        get("/negocio/{negocio}/equipos") { val me = call.me(); call.respond(datos.devices(call.biz(me).id)) }
        post("/negocio/{negocio}/equipos/quitar") {
            val me = call.me()
            val b = call.biz(me)
            val id = call.receive<CuentaQuitarEquipo>().id
            val d = datos.devices(b.id).firstOrNull { it.id == id }
            if (d == null) {
                // Dos clics o la lista vieja en otra pestaña: si ya estaba quitado, no es un error.
                if (s.control.devices(b.id).any { it.id == id && it.revoked }) return@post call.respond(datos.devices(b.id))
                throw ApiError(HttpStatusCode.NotFound, "Ese equipo no está en el negocio")
            }
            s.removeDevice(b.id, d.id, "Quitado desde Mi cuenta", d.name, where = "Mi cuenta")
            call.respond(datos.devices(b.id))
        }

        // ---------- Usuarios y accesos ----------
        get("/negocio/{negocio}/usuarios") { val me = call.me(); call.respond(datos.users(call.biz(me).id, full = true)) }
        post("/negocio/{negocio}/usuarios/quitar") {
            val me = call.me()
            val b = call.biz(me)
            datos.removeUser(b.id, call.receive<CuentaQuitarUsuario>().id)
            call.respond(datos.users(b.id, full = true))
        }

        // ---------- Mis negocios y Exportar (solo los negocios de esta cuenta) ----------
        get("/negocios") { val me = call.me(); call.respond(s.control.businessesOf(me.id).map { datos.businessCard(it) }) }
        get("/negocio/{negocio}/conteos") { val me = call.me(); call.respond(datos.counts(call.biz(me).id)) }

        // ---------- Datos para mis facturas ----------
        get("/negocio/{negocio}/facturacion") { val me = call.me(); call.respond(datos.billingData(call.biz(me).id)) }
        post("/negocio/{negocio}/facturacion") {
            val me = call.me()
            call.respond(datos.saveBillingData(call.biz(me).id, call.receive<CuentaFacturas>()))
        }
    }

    // El recibo imprimible de un pago aprobado (una página propia: "Imprimir / Guardar PDF").
    get("/cuenta/recibo/{negocio}/{pago}") {
        val me = s.cuentaOf(call, datos) ?: return@get call.respondRedirect("/cuenta")
        val b = own(me, call.parameters["negocio"]?.toLongOrNull())
        val html = datos.receiptHtml(b, call.parameters["pago"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe"))
        call.secureHeaders()
        call.response.headers.append("Cache-Control", "no-store")
        call.respondText(html, ContentType.Text.Html)
    }

    // Exportar mis datos: un Excel con productos, clientes y ventas que se escribe por partes (no se carga todo en memoria).
    get("/cuenta/exportar/{negocio}") {
        val me = s.cuentaOf(call, datos) ?: return@get call.respondRedirect("/cuenta")
        val b = own(me, call.parameters["negocio"]?.toLongOrNull())
        if (!exportLimit.allow("exportar:" + me.id)) throw ApiError(HttpStatusCode.TooManyRequests, "Ya exportaste varias veces seguidas. Espera unos minutos.")
        if (!s.tenants.exists(b.id)) throw ApiError(HttpStatusCode.NotFound, "Este negocio todavía no tiene datos")
        if (!exports.tryAcquire(20, java.util.concurrent.TimeUnit.SECONDS)) throw ApiError(HttpStatusCode.ServiceUnavailable, "Ahora mismo se están exportando otros datos. Inténtalo en un minuto.")
        try {
            call.response.headers.append(HttpHeaders.ContentDisposition, "attachment; filename=\"${CuentaExportar.fileName(b.name)}\"")
            call.response.headers.append("Cache-Control", "no-store")
            call.respondOutputStream(ContentType.parse("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) {
                s.tenants.use(b.id) { repo -> CuentaExportar.write(repo, this) }
            }
        } finally { exports.release() }
    }
}

private fun ApplicationCall.secureHeaders() {
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "same-origin")
    response.headers.append("X-Robots-Tag", "noindex")
}

/** La página de Mi cuenta (entrar y el menú; lo demás lo pide cuenta.js). */
private suspend fun ApplicationCall.cuentaPage() {
    val html = CuentaDatos::class.java.getResource("/cuenta/index.html")?.readText()
        ?: return respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
    secureHeaders()
    response.headers.append("Cache-Control", "no-cache")
    respondText(html.replace("{{V}}", com.vitrinapos.AppInfo.VERSION), ContentType.Text.Html)
}
