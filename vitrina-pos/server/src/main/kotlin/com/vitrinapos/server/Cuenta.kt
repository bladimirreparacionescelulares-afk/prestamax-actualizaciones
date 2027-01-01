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
import io.ktor.server.request.receiveParameters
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
    /** La cookie del paso del código (10 minutos entre la contraseña y el código) y la del navegador (huella al azar). */
    const val STEP = "vp_paso"
    const val NAV = "vp_nav"
    /** Lo delicado pide la contraseña (y el código) otra vez: la página muestra "Confirma que eres tú" y lo repite. */
    const val CONFIRM = "Confirma que eres tú para seguir"
    val NEED_CONFIRM = HttpStatusCode(428, "Confirma que eres tú")
    /** "No pedir el código en este navegador": 30 días. */
    const val TRUST_DAYS = 30

    /** "eld•••••@gmail.com". */
    fun mask(email: String): String {
        val at = email.indexOf('@').takeIf { it > 0 } ?: return "•••••"
        return email.take(minOf(3, at)) + "•••••" + email.substring(at)
    }

    /** Una huella corta de la contraseña guardada: si la contraseña cambia, las sesiones de antes dejan de valer. */
    fun print(hash: String) = Secure.sha256("mi-cuenta|$hash").take(16)
}

/** La cuenta que entró en Mi cuenta (ya revisada contra la base). */
internal data class CuentaCtx(val id: Long, val email: String, val name: String, val since: Long, val gen: Int, val print: String, val sid: String)

// ---------- Lo que se manda a la página ----------

@Serializable data class CuentaEntrar(val email: String = "", val password: String = "")
@Serializable data class CuentaNegocio(val id: Long, val name: String, val type: String, val initials: String, val logo: Boolean, val plan: String, val state: String)
/** La cuenta que entró. Con la verificación en dos pasos, al entrar puede venir [step] = "codigo" (sin datos) con el [method] y el correo tapado ([hint]). */
@Serializable data class CuentaYo(
    val name: String, val email: String, val businesses: List<CuentaNegocio>, val support: String = "", val latest: String = "",
    val step: String = "", val method: String = "", val hint: String = "",
)
@Serializable data class CuentaCodigo(val code: String = "", val backup: Boolean = false, val trust: Boolean = false)
/** Una fila de "Dónde has entrado": [current] es este navegador; [open], una sesión de Mi cuenta que se puede cerrar. */
@Serializable data class CuentaAcceso(val id: Long, val at: Long, val type: String, val browser: String, val place: String, val current: Boolean, val open: Boolean)
@Serializable data class CuentaSeguridad(
    val active: Boolean, val method: String, val since: Long?, val backupLeft: Int, val accesses: List<CuentaAcceso>, val devices: Int, val hint: String,
)
/** Paso 2 de activar: con la app, la clave (en grupos de 4) y el QR como SVG; por correo, el correo tapado. */
@Serializable data class CuentaDosPasosInicio(val method: String, val secret: String = "", val qr: String = "", val hint: String = "")
@Serializable data class CuentaMetodo(val method: String = "app")
@Serializable data class CuentaRespaldo(val codes: List<String>)
@Serializable data class CuentaConfirmar(val password: String = "", val code: String = "", val backup: Boolean = false)
@Serializable data class CuentaCerrarSesion(val id: Long = 0)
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
    // Con la verificación en dos pasos, también el código (o el pase de 10 minutos que dio al tratar de entrar).
    fun ownerBusiness(call: ApplicationCall, email: String, password: String, businessId: Long?, code: String, backup: Boolean, ticket: String): Long {
        val acc = s.checkOwner(email, password, call)
        s.secondStep(acc, code, backup, ticket, call)
        val (biz, member) = s.accessibleBusiness(acc, businessId)
        if (member != null) throw ApiError(HttpStatusCode.Forbidden, "Pídele al dueño del negocio que quite uno")
        return biz.id
    }
    post("/sesion/equipos") {
        val r = call.receive<LoginDevicesRequest>()
        if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
        val biz = ownerBusiness(call, r.email, r.password, r.businessId, r.code, r.backup, r.ticket)
        call.respond(datos.devices(biz).map { LoginDevice(it.id, it.name, it.platform, it.version, it.lastUse ?: it.created) })
    }
    post("/sesion/equipos/quitar") {
        val r = call.receive<RemoveLoginDeviceRequest>()
        if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
        val biz = ownerBusiness(call, r.email, r.password, r.businessId, r.code, r.backup, r.ticket)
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

internal fun VitrinaServer.startSession(call: ApplicationCall, accountId: Long, gen: Int, print: String, sid: String, since: Long = System.currentTimeMillis()) {
    val now = System.currentTimeMillis()
    val exp = minOf(now + CuentaSesion.IDLE, since + CuentaSesion.MAX)
    // [sid]: la fila de "Dónde has entrado" de esta sesión (se puede cerrar sola desde otro navegador).
    val token = Secure.sign(config.tokenSecret, Claims("cuenta", 0, device = "$gen.$since.$print.$sid", account = accountId, exp = exp))
    call.setSession(token, ((exp - now) / 1000).coerceAtLeast(1))
}

private fun ApplicationCall.endSession() = setSession("", 0)

private fun ApplicationCall.cookie(name: String, value: String, maxAgeS: Long) {
    val secure = if (localHost()) "" else "; Secure"
    response.headers.append(HttpHeaders.SetCookie, "$name=$value; Path=/cuenta; Max-Age=$maxAgeS; HttpOnly; SameSite=Strict$secure")
}

/** La cookie al azar de este navegador (la crea si no hay): para saber si ya entró antes y "no pedir el código por 30 días". */
private fun ApplicationCall.navigator(): String =
    request.cookies[CuentaSesion.NAV]?.takeIf { it.length in 20..64 && it.all { c -> c.isLetterOrDigit() || c == '-' || c == '_' } }
        ?: Secure.token(24).also { cookie(CuentaSesion.NAV, it, 400L * 86_400) }

/** La cuenta de la cookie, revisada contra la base (sigue existiendo, misma contraseña, no se cerraron sus sesiones), o null. */
internal fun VitrinaServer.cuentaOf(call: ApplicationCall, datos: CuentaDatos, now: Long = System.currentTimeMillis()): CuentaCtx? {
    val raw = call.request.cookies[CuentaSesion.COOKIE]?.takeIf { it.isNotBlank() } ?: return null
    val c = Secure.verify(config.tokenSecret, raw, now)?.takeIf { it.kind == "cuenta" && it.account > 0 } ?: return null
    val parts = c.device.split('.')
    if (parts.size != 4 || parts[3].isEmpty()) return null
    val gen = parts[0].toIntOrNull() ?: return null
    val since = parts[1].toLongOrNull() ?: return null
    if (now - since > CuentaSesion.MAX) return null
    val row = datos.account(c.account) ?: return null
    if (row.gen != gen || !Secure.same(parts[2], CuentaSesion.print(row.hash))) return null
    // La cerraron desde "Dónde has entrado" (o con "Cerrar en todos los navegadores").
    if (!seguridad.sessionOpen(row.id, parts[3])) return null
    return CuentaCtx(row.id, row.email, row.name, since, row.gen, parts[2], parts[3])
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
        if (renew) s.startSession(this, me.id, me.gen, me.print, me.sid, me.since)
        return me
    }

    /** El negocio pedido, solo si es de esta cuenta (si no, como si no existiera). */
    fun own(me: CuentaCtx, id: Long?): com.vitrinapos.server.Business =
        s.control.businessesOf(me.id).firstOrNull { it.id == id } ?: throw ApiError(HttpStatusCode.NotFound, CuentaSesion.NOT_YOURS)

    fun ApplicationCall.biz(me: CuentaCtx) = own(me, parameters["negocio"]?.toLongOrNull())

    /** Lo delicado: hace falta haber confirmado la contraseña (y el código) en los últimos 10 minutos. */
    fun needConfirm(me: CuentaCtx) { if (!s.seguridad.confirmed(me.id, me.sid)) throw ApiError(CuentaSesion.NEED_CONFIRM, CuentaSesion.CONFIRM) }

    /** Contraseña buena (con el mismo bloqueo de siempre); si no, "no es correcta" sin cerrar la sesión. */
    fun ApplicationCall.checkPassword(me: CuentaCtx, password: String): Account = try { s.checkOwner(me.email, password) } catch (e: ApiError) {
        if (e.status == HttpStatusCode.Unauthorized) throw ApiError(HttpStatusCode.BadRequest, "La contraseña no es correcta") else throw e
    }

    fun codeError(r: SeguridadCuenta.Check) {
        when (r) {
            is SeguridadCuenta.Check.Wrong -> throw ApiError(HttpStatusCode.BadRequest,
                "El código no es correcto. " + if (r.left == 1) "Te queda 1 intento." else "Te quedan ${r.left} intentos.")
            is SeguridadCuenta.Check.Locked -> throw ApiError(HttpStatusCode.Locked, "Demasiados códigos malos. Vuelve a intentar en 15 minutos.")
            SeguridadCuenta.Check.Ok -> Unit
        }
    }

    /** Termina de entrar: recuerda el navegador, anota la entrada, abre la sesión y avisa por correo si el navegador es nuevo. */
    fun ApplicationCall.finishLogin(row: CuentaDatos.AccountRow, nav: String, trust: Boolean): CuentaYo {
        val print = s.seguridad.browserPrint(row.id, nav)
        val known = s.seguridad.knownBrowser(row.id, print)
        s.seguridad.rememberBrowser(row.id, print, if (trust) CuentaSesion.TRUST_DAYS else null)
        val browser = SeguridadCuenta.browserName(request.header(HttpHeaders.UserAgent))
        val place = s.placeOf(this)
        val sid = Secure.token(18)
        s.seguridad.logAccess(row.id, "mi-cuenta", browser, place, sid)
        s.startSession(this, row.id, row.gen, CuentaSesion.print(row.hash), sid)
        if (!known) s.avisos.newBrowser(row.id, browser, place, siteOrigin())
        return datos.me(row.id, row.email, row.name)
    }

    /** Manda el código de entrar por correo (si es el método); null si se pidió otro hace menos de 45 segundos. */
    fun sendLoginCode(accountId: Long, email: String): Boolean {
        val code = s.seguridad.newEmailCode(accountId) ?: return false
        s.mail.send(email, "Tu código para entrar a Vitrina POS: $code",
            "Tu código para entrar a Mi cuenta de Vitrina POS es $code. Vence en 10 minutos.\n\nSi no fuiste tú, alguien sabe tu contraseña: cámbiala en Mi cuenta → Seguridad o con \"Olvidé mi contraseña\".\n\nNunca te pediremos este código por teléfono ni por WhatsApp.\n— Vitrina POS")
        return true
    }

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
            val nav = call.navigator()
            // Verificación en dos pasos: falta el código (salvo en un navegador de confianza por 30 días).
            if (s.seguridad.active(row.id) && !s.seguridad.trustedBrowser(row.id, s.seguridad.browserPrint(row.id, nav))) {
                val method = s.seguridad.method(row.id)
                val exp = System.currentTimeMillis() + 10 * 60_000L
                val step = Secure.sign(s.config.tokenSecret, Claims("cuenta-paso", 0, device = CuentaSesion.print(row.hash) + "." + nav, account = row.id, exp = exp))
                call.cookie(CuentaSesion.STEP, step, 600)
                if (method == "correo") sendLoginCode(row.id, row.email)
                return@post call.respond(CuentaYo("", "", emptyList(), step = "codigo", method = method, hint = CuentaSesion.mask(row.email)))
            }
            call.respond(call.finishLogin(row, nav, false))
        }
        /** El paso del código: la cookie del paso (10 minutos, de la misma contraseña y el mismo navegador) y el código. */
        fun ApplicationCall.stepAccount(): CuentaDatos.AccountRow {
            if (request.header(CuentaSesion.HEADER) != "1") throw ApiError(HttpStatusCode.Forbidden, "Pedido no válido")
            val raw = request.cookies[CuentaSesion.STEP]?.takeIf { it.isNotBlank() }
            val c = raw?.let { Secure.verify(s.config.tokenSecret, it) }?.takeIf { it.kind == "cuenta-paso" && it.account > 0 }
                ?: throw ApiError(HttpStatusCode.Unauthorized, "Pasaron más de 10 minutos. Escribe tu correo y tu contraseña otra vez.")
            val row = datos.account(c.account) ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo")
            val (print, nav) = c.device.split('.', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            if (!Secure.same(print, CuentaSesion.print(row.hash)) || nav != request.cookies[CuentaSesion.NAV])
                throw ApiError(HttpStatusCode.Unauthorized, "Escribe tu correo y tu contraseña otra vez.")
            return row
        }
        post("/entrar/codigo") {
            call.response.headers.append("Cache-Control", "no-store")
            if (!loginLimit.allow("codigo:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
            val row = call.stepAccount()
            val r = call.receive<CuentaCodigo>()
            val check = s.seguridad.verify(row.id, r.code, r.backup)
            if (check !is SeguridadCuenta.Check.Ok) s.seguridad.logAccess(row.id, "fallido", SeguridadCuenta.browserName(call.request.header(HttpHeaders.UserAgent)) + " · código", s.placeOf(call))
            codeError(check)
            call.cookie(CuentaSesion.STEP, "", 0)
            call.respond(call.finishLogin(row, call.request.cookies[CuentaSesion.NAV].orEmpty(), r.trust))
        }
        post("/entrar/reenviar") {
            call.response.headers.append("Cache-Control", "no-store")
            if (!loginLimit.allow("codigo:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
            val row = call.stepAccount()
            if (s.seguridad.method(row.id) != "correo") throw ApiError(HttpStatusCode.BadRequest, "Tu código sale en tu app de códigos")
            if (!sendLoginCode(row.id, row.email)) throw ApiError(HttpStatusCode.TooManyRequests, "Espera un momento antes de pedir otro código")
            call.respond(Message(message = "Te mandamos otro código"))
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
            s.seguridad.closeAllSessions(me.id)
            s.seguridad.untrustBrowsers(me.id)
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
            s.startSession(call, me.id, me.gen, CuentaSesion.print(hash), me.sid)
            s.seguridad.untrustBrowsers(me.id)
            s.avisos.passwordChanged(me.id, "Mi cuenta · " + SeguridadCuenta.browserName(call.request.header(HttpHeaders.UserAgent)), s.placeOf(call), call.siteOrigin())
            call.respond(Message(message = "Contraseña cambiada. En tus equipos no cambia nada; la próxima vez que entres en uno nuevo, usa la nueva."))
        }

        get("/negocio/{negocio}/resumen") { val me = call.me(); call.respond(datos.summary(call.biz(me))) }
        get("/negocio/{negocio}/logo") {
            val me = call.me()
            val f = datos.logo(call.biz(me).id) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "Sin logo"))
            call.response.headers.append("X-Content-Type-Options", "nosniff")
            call.respondStored(f)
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
            needConfirm(me)
            s.autoRenew.remove(b.id)
            call.respond(s.billing.view(b.id))
        }
        post("/negocio/{negocio}/tarjeta") {
            val me = call.me()
            call.biz(me)
            needConfirm(me)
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
            needConfirm(me)
            s.removeDevice(b.id, d.id, "Quitado desde Mi cuenta", d.name, where = "Mi cuenta")
            call.respond(datos.devices(b.id))
        }

        // ---------- Usuarios y accesos ----------
        get("/negocio/{negocio}/usuarios") { val me = call.me(); call.respond(datos.users(call.biz(me).id, full = true)) }
        post("/negocio/{negocio}/usuarios/quitar") {
            val me = call.me()
            val b = call.biz(me)
            val id = call.receive<CuentaQuitarUsuario>().id
            // Lo que no se puede (el dueño, el último administrador, uno que no está) contesta su error sin pedir confirmar.
            if (datos.users(b.id, full = true).any { it.id == id && it.canRemove }) needConfirm(me)
            datos.removeUser(b.id, id)
            call.respond(datos.users(b.id, full = true))
        }

        // ---------- Mis negocios y Exportar (solo los negocios de esta cuenta) ----------
        get("/negocios") { val me = call.me(); call.respond(s.control.businessesOf(me.id).map { datos.businessCard(it) }) }
        get("/negocio/{negocio}/conteos") { val me = call.me(); call.respond(datos.counts(call.biz(me).id)) }

        // ---------- Seguridad (maquetas S1, S2 y S4) ----------
        fun seguridadView(me: CuentaCtx): CuentaSeguridad {
            val st = s.seguridad.state(me.id)
            val list = s.seguridad.accesses(me.id).map {
                CuentaAcceso(it.id, it.at, it.type, it.browser, it.place, it.session.isNotEmpty() && it.session == me.sid,
                    it.session.isNotEmpty() && !it.closed && System.currentTimeMillis() - it.last < CuentaSesion.IDLE)
            }
            val devices = s.control.businessesOf(me.id).sumOf { b -> datos.devices(b.id).size }
            return CuentaSeguridad(st.active, st.method, st.since, st.backupLeft, list, devices, CuentaSesion.mask(me.email))
        }
        get("/seguridad") { val me = call.me(); call.respond(seguridadView(me)) }
        // Antes de abrir el enlace de exportar: si ya confirmó en estos 10 minutos ({on: true}).
        get("/confirmado") { val me = call.me(); call.respond(CuentaAuto(s.seguridad.confirmed(me.id, me.sid))) }
        // "Confirma que eres tú": la contraseña y, con la verificación encendida, el código. Vale 10 minutos en esta sesión.
        post("/confirmar") {
            val me = call.me()
            if (!passLimit.allow("clave:" + me.id) || !loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
            val r = call.receive<CuentaConfirmar>()
            call.checkPassword(me, r.password)
            if (s.seguridad.active(me.id)) {
                if (r.code.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe el código")
                codeError(s.seguridad.verify(me.id, r.code, r.backup))
            }
            s.seguridad.confirmSession(me.id, me.sid)
            call.respond(Message(message = "Listo"))
        }
        post("/seguridad/codigo-correo") {
            // Para confirmar con el método por correo: manda un código nuevo.
            val me = call.me()
            if (s.seguridad.method(me.id) != "correo" || !s.seguridad.active(me.id)) throw ApiError(HttpStatusCode.BadRequest, "Tu código sale en tu app de códigos")
            if (!sendLoginCode(me.id, me.email)) throw ApiError(HttpStatusCode.TooManyRequests, "Espera un momento antes de pedir otro código")
            call.respond(Message(message = "Te mandamos un código"))
        }
        // Activar: paso 1 elegir, paso 2 escanear (o el código del correo), paso 3 los códigos de respaldo.
        post("/seguridad/empezar") {
            val me = call.me()
            needConfirm(me)
            val method = call.receive<CuentaMetodo>().method
            if (s.seguridad.active(me.id)) throw ApiError(HttpStatusCode.Conflict, "La verificación ya está encendida")
            if (method == "correo") {
                s.seguridad.startEmail(me.id)
                if (!sendLoginCode(me.id, me.email)) throw ApiError(HttpStatusCode.TooManyRequests, "Espera un momento antes de pedir otro código")
                return@post call.respond(CuentaDosPasosInicio("correo", hint = CuentaSesion.mask(me.email)))
            }
            val secret = s.seguridad.startApp(me.id) ?: throw ApiError(HttpStatusCode.Conflict, "La verificación ya está encendida")
            call.respond(CuentaDosPasosInicio("app", Totp.spaced(secret), Reservas.qrSvg(Totp.uri(secret, me.email))))
        }
        post("/seguridad/comprobar") {
            val me = call.me()
            needConfirm(me)
            if (!passLimit.allow("codigo:" + me.id)) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
            val codes = s.seguridad.confirm(me.id, call.receive<CuentaCodigo>().code)
                ?: throw ApiError(HttpStatusCode.BadRequest, "El código no es correcto. Revisa que sea el de Vitrina POS y que la hora del celular esté bien.")
            s.avisos.twoFactorOn(me.id, s.seguridad.method(me.id), call.siteOrigin())
            call.respond(CuentaRespaldo(codes))
        }
        post("/seguridad/respaldo") {
            val me = call.me()
            needConfirm(me)
            if (!s.seguridad.active(me.id)) throw ApiError(HttpStatusCode.BadRequest, "La verificación está apagada")
            call.respond(CuentaRespaldo(s.seguridad.newBackups(me.id)))
        }
        post("/seguridad/apagar") {
            val me = call.me()
            needConfirm(me)
            if (!s.seguridad.active(me.id)) return@post call.respond(seguridadView(me))
            s.seguridad.disable(me.id)
            s.seguridad.untrustBrowsers(me.id)
            s.avisos.twoFactorOff(me.id, call.siteOrigin())
            call.respond(seguridadView(me))
        }
        post("/seguridad/cerrar") {
            val me = call.me(renew = false)
            val id = call.receive<CuentaCerrarSesion>().id
            if (!s.seguridad.closeSession(me.id, id)) throw ApiError(HttpStatusCode.NotFound, "Esa sesión ya no está")
            // Si cerró la suya, se va; si no, sigue.
            if (s.seguridad.sessionOpen(me.id, me.sid)) s.startSession(call, me.id, me.gen, me.print, me.sid, me.since) else call.endSession()
            call.respond(seguridadView(me))
        }

        // ---------- Datos para mis facturas ----------
        get("/negocio/{negocio}/facturacion") { val me = call.me(); call.respond(datos.billingData(call.biz(me).id)) }
        post("/negocio/{negocio}/facturacion") {
            val me = call.me()
            call.respond(datos.saveBillingData(call.biz(me).id, call.receive<CuentaFacturas>()))
        }
    }

    // "No fui yo" (en cada correo de aviso): una página con un botón (un enlace no hace nada solo: los lectores de correo
    // abren los enlaces). El botón cierra Mi cuenta en todos lados, quita el equipo nuevo si el aviso era de uno, deja sin
    // valor la contraseña (quien la sepa ya no entra en ningún equipo nuevo) y manda un código para poner otra.
    val noFuiYoLimit = RateLimiter(5)
    fun noFuiYoClaims(t: String?) = t?.let { Secure.verify(s.config.tokenSecret, it) }?.takeIf { it.kind == AvisosSeguridad.KIND && it.account > 0 }
    get("/cuenta/no-fui-yo") {
        val t = call.request.queryParameters["t"].orEmpty()
        val ok = noFuiYoClaims(t) != null
        call.secureHeaders()
        call.response.headers.append("Cache-Control", "no-store")
        call.respondText(noFuiYoPage(if (ok) "pregunta" else "vencido", t), ContentType.Text.Html)
    }
    post("/cuenta/no-fui-yo") {
        call.secureHeaders()
        call.response.headers.append("Cache-Control", "no-store")
        val t = call.receiveParameters()["t"]
        val c = noFuiYoClaims(t)
        if (c == null || !noFuiYoLimit.allow("nofuiyo:" + call.ip())) return@post call.respondText(noFuiYoPage("vencido", ""), ContentType.Text.Html)
        val acc = s.control.account(c.account) ?: return@post call.respondText(noFuiYoPage("vencido", ""), ContentType.Text.Html)
        // Seguridad (fase 1): cada enlace "No fui yo" sirve una sola vez (quien lo tuviera no puede bloquear al dueño una y
        // otra vez durante los 7 días que dura).
        val usedKey = "nofuiyo.usado." + Secure.sha256(t.orEmpty()).take(40)
        if (!s.control.setting(usedKey).isNullOrEmpty()) return@post call.respondText(noFuiYoPage("vencido", ""), ContentType.Text.Html)
        s.control.setSetting(usedKey, System.currentTimeMillis().toString())
        datos.closeAll(acc.id)
        s.seguridad.closeAllSessions(acc.id)
        s.seguridad.untrustBrowsers(acc.id)
        if (c.device.isNotEmpty()) for (b in s.control.businessesOf(acc.id)) {
            if (s.control.devices(b.id).any { it.id == c.device && !it.revoked })
                s.removeDevice(b.id, c.device, "Quitado con \"No fui yo\"", "Desde el correo de aviso", where = "Mi cuenta")
        }
        // La contraseña de antes deja de servir (también cierra las fichas de dueño); los equipos ya autorizados siguen.
        s.control.setPassword(acc.id, Secure.hashPassword(Secure.token(32) + "Aa1"), false)
        val code = Secure.digits(6)
        s.control.addResetCode(acc.id, Secure.sha256("${acc.id}:$code"), 30, force = true)
        s.mail.send(acc.email, "Tu código para Vitrina POS: $code",
            "Hola ${acc.name}:\n\nTocaste \"No fui yo\". Cerramos Mi cuenta en todos los navegadores y tu contraseña de antes ya no sirve.\n\nTu código para poner una contraseña nueva es $code. Vence en 30 minutos.\n\nTus equipos con la app siguen funcionando.\n— Vitrina POS")
        s.seguridad.logAccess(acc.id, "no-fui-yo", SeguridadCuenta.browserName(call.request.header(HttpHeaders.UserAgent)), s.placeOf(call))
        call.respondText(noFuiYoPage("listo", "", acc.email), ContentType.Text.Html)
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
        // Lo delicado: la página pide "Confirma que eres tú" antes de abrir este enlace.
        if (!s.seguridad.confirmed(me.id, me.sid)) throw ApiError(CuentaSesion.NEED_CONFIRM, CuentaSesion.CONFIRM)
        if (!exportLimit.allow("exportar:" + me.id)) throw ApiError(HttpStatusCode.TooManyRequests, "Ya exportaste varias veces seguidas. Espera unos minutos.")
        if (!s.tenants.exists(b.id)) throw ApiError(HttpStatusCode.NotFound, "Este negocio todavía no tiene datos")
        if (!exports.tryAcquire(20, java.util.concurrent.TimeUnit.SECONDS)) throw ApiError(HttpStatusCode.ServiceUnavailable, "Ahora mismo se están exportando otros datos. Inténtalo en un minuto.")
        try {
            s.avisos.exported(me.id, b.name, call.siteOrigin())
            call.response.headers.append(HttpHeaders.ContentDisposition, "attachment; filename=\"${CuentaExportar.fileName(b.name)}\"")
            call.response.headers.append("Cache-Control", "no-store")
            call.respondOutputStream(ContentType.parse("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) {
                s.tenants.use(b.id) { repo -> CuentaExportar.write(repo, this) }
            }
        } finally { exports.release() }
    }
}

/** La página de "No fui yo": [state] pregunta (con el botón), listo (con el enlace para poner la contraseña) o vencido. */
private fun noFuiYoPage(state: String, token: String, email: String = ""): String {
    fun esc(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    val v = com.vitrinapos.AppInfo.VERSION
    val body = when (state) {
        "pregunta" -> """<h1>¿No fuiste tú?</h1>
<p class="mut">Al tocar el botón:</p>
<ul class="nfy"><li>Mi cuenta se cierra en todos los navegadores.</li><li>Si el aviso era de un equipo nuevo, ese equipo deja de entrar.</li><li>Tu contraseña de antes deja de servir y te mandamos un código al correo para poner una nueva.</li></ul>
<p class="mut">Tus equipos con la app siguen funcionando.</p>
<form method="post" action="/cuenta/no-fui-yo"><input type="hidden" name="t" value="${esc(token)}"><button class="bt r" type="submit">Proteger mi cuenta</button></form>
<a class="lk" href="/cuenta">Sí fui yo: no hacer nada</a>"""
        "listo" -> """<h1>Listo: tu cuenta está protegida</h1>
<p class="mut">Cerramos Mi cuenta en todos los navegadores y tu contraseña de antes ya no sirve. Te mandamos un código de 6 números a tu correo: con él pones una contraseña nueva.</p>
<a class="bt g" href="/cuenta?recuperar=1&amp;correo=${esc(java.net.URLEncoder.encode(email, Charsets.UTF_8))}">Poner una contraseña nueva</a>
<p class="mut">Si crees que alguien sabe la contraseña de tu correo, cámbiala también.</p>"""
        else -> """<h1>Este enlace ya no sirve</h1>
<p class="mut">Vence a los 7 días. Si crees que alguien entró a tu cuenta, cambia tu contraseña con "Olvidé mi contraseña".</p>
<a class="bt g" href="/cuenta">Ir a Mi cuenta</a>"""
    }
    return """<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Proteger mi cuenta · Vitrina POS</title><meta name="robots" content="noindex"><meta name="theme-color" content="#0d3d33">
<link rel="icon" href="/sitio/a/logo.svg?v=$v" type="image/svg+xml"><link rel="stylesheet" href="/cuenta/a/cuenta.css?v=$v"></head>
<body><div class="entrar"><header class="wn"><a class="wl" href="/sitio"><img src="/sitio/a/logo.svg?v=$v" alt="" width="30" height="30">Vitrina POS</a><span class="me">Mi cuenta</span></header>
<main class="ecard nfyc">$body</main></div></body></html>"""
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
