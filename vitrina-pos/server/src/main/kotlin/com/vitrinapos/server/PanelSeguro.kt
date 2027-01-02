package com.vitrinapos.server

import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.hooks.ResponseSent
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.util.AttributeKey
import kotlinx.serialization.Serializable
import java.net.InetAddress

@Serializable data class PanelLogin(val token: String = "", val code: String = "")
@Serializable data class PanelSession(val token: String, val exp: Long, val twoFactor: Boolean)
@Serializable data class PanelLastLogin(val at: Long, val place: String, val browser: String)
@Serializable data class PanelLogRow(val at: Long, val action: String, val detail: String, val place: String)
@Serializable data class PanelSecurity(
    val twoFactor: Boolean, val ips: List<String>, val lastLogin: PanelLastLogin?, val failed24h: Int, val log: List<PanelLogRow>,
    /** Minutos sin uso antes de que se cierre la sesión del panel. */
    val idleMinutes: Int = 15,
    /** La dirección desde donde se está usando el panel ahora (para escribirla en vitrina-panel-ips). */
    val yourIp: String = "",
)
@Serializable data class PanelLoginInfo(val twoFactor: Boolean)

/**
 * Seguridad del panel administrativo (maqueta S7): la clave del panel + el código de la app de códigos (PANEL_TOTP, se
 * configura en el servidor con vitrina-panel-2fa), una sesión corta que se cierra a los 15 minutos sin uso (máximo 12
 * horas), las direcciones desde donde se puede entrar (PANEL_IPS, opcional) y el registro de lo que se hizo en el panel.
 *
 * La clave del panel (ADMIN_TOKEN) ya no se guarda en el navegador: con ella y el código se pide una sesión del panel
 * (firmada con TOKEN_SECRET). Con la verificación encendida, la clave sola solo sirve desde el mismo servidor (los
 * comandos vitrina-copias, vitrina-correo y el vigía la usan con curl a 127.0.0.1). Sin PANEL_TOTP la clave sigue sirviendo
 * desde cualquier lugar como antes.
 */
class PanelSeguro(private val s: VitrinaServer) {
    /** Reloj (las pruebas lo adelantan). */
    internal var clock: () -> Long = System::currentTimeMillis

    private val config get() = s.config
    val twoFactor: Boolean get() = config.panelTotp.isNotBlank()
    val ips: List<String> get() = config.panelIps

    /** Intentos fallidos con la clave del panel (por dirección): se frena a quien intente adivinarla. */
    private val failures = RateLimiter(10)
    /** A lo más tantos intentos fallidos anotados por hora (si alguien insiste desde muchas direcciones, no llena la base). */
    private val failLog = RateLimiter(300, 3_600_000L)
    private val lock = Any()

    /**
     * Cambia si cambia la clave del panel o la de la app: así una sesión de antes deja de servir al apagar, encender o
     * cambiar la verificación (vitrina-panel-2fa) o la clave.
     */
    private val generation: String get() = Secure.sha256("sesion-panel|${config.adminToken}|${config.panelTotp}").take(16)

    // ---------- Quién pide ----------

    /** El pedido viene del mismo servidor (curl a 127.0.0.1 de los comandos), no a través de Caddy (que siempre pone X-Forwarded-For). */
    fun isServer(call: ApplicationCall): Boolean {
        val direct = call.request.origin.remoteHost
        val loop = direct == "127.0.0.1" || direct == "::1" || direct == "0:0:0:0:0:0:0:1" || direct == "localhost"
        return loop && call.request.header("X-Forwarded-For") == null && call.request.header("Forwarded") == null
    }

    /** La dirección está en PANEL_IPS (o no hay lista). Acepta direcciones sueltas y rangos (200.88.1.0/24). */
    fun allowedIp(ip: String): Boolean = ips.isEmpty() || ips.any { ipMatches(it, ip) }

    private fun placeOf(call: ApplicationCall): String =
        if (isServer(call)) "En el servidor" else s.placeOf(call)

    private fun browserOf(call: ApplicationCall): String =
        if (isServer(call)) "Comando del servidor" else SeguridadCuenta.browserName(call.request.header("User-Agent"))

    fun checkIpPublic(call: ApplicationCall) = checkIp(call)

    private fun checkIp(call: ApplicationCall) {
        if (!isServer(call) && !allowedIp(call.ip())) throw ApiError(HttpStatusCode.Forbidden, "No disponible")
    }

    // ---------- Entrar ----------

    /** POST /admin/v1/entrar: la clave y (si está encendida) el código; devuelve una sesión del panel de 15 minutos. */
    fun login(call: ApplicationCall, r: PanelLogin): PanelSession {
        checkIp(call)
        val ip = call.ip()
        val now = clock()
        if (failures.full("admin:$ip", now)) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
        val token = r.token.trim()
        val goodToken = config.adminToken.isNotBlank() && token.isNotEmpty() && Secure.same(token, config.adminToken)
        val wrongMsg = if (twoFactor) "La clave o el código no es correcto" else "Clave incorrecta"
        if (!goodToken) { failed(call, "Clave incorrecta"); throw ApiError(HttpStatusCode.Unauthorized, wrongMsg) }
        if (twoFactor) {
            if (r.code.count { it.isDigit() } != 6) throw ApiError(HttpStatusCode.BadRequest, "Escribe los 6 números de tu app de códigos")
            when (val check = checkCode(r.code, now)) {
                is CodeCheck.Locked -> throw ApiError(HttpStatusCode.TooManyRequests, lockedText(check.until, now))
                is CodeCheck.Wrong -> {
                    failed(call, "Código incorrecto")
                    if (check.lockedUntil != null) {
                        s.seguridad.panelLog("Se bloqueó la entrada al panel por 15 minutos", "5 códigos incorrectos seguidos", placeOf(call))
                        throw ApiError(HttpStatusCode.TooManyRequests, lockedText(check.lockedUntil, now))
                    }
                    throw ApiError(HttpStatusCode.Unauthorized, wrongMsg)
                }
                CodeCheck.Ok -> Unit
            }
        }
        s.seguridad.panelLog("Entró al panel", browserOf(call), placeOf(call))
        val exp = now + IDLE_MS
        return PanelSession(Secure.sign(config.tokenSecret, Claims(KIND, 0, device = generation, user = now, exp = exp)), exp, twoFactor)
    }

    private fun lockedText(until: Long, now: Long): String {
        val min = ((until - now + 59_999) / 60_000).coerceAtLeast(1)
        return "Demasiados códigos incorrectos. Espera $min ${if (min == 1L) "minuto" else "minutos"} y prueba otra vez."
    }

    private fun failed(call: ApplicationCall, why: String) {
        failures.allow("admin:" + call.ip(), clock())
        if (failLog.allow("panel", clock())) s.seguridad.panelLog(FAILED, why, placeOf(call))
    }

    private sealed class CodeCheck {
        object Ok : CodeCheck()
        data class Wrong(val lockedUntil: Long?) : CodeCheck()
        data class Locked(val until: Long) : CodeCheck()
    }

    /**
     * El código de la app: 5 malos seguidos bloquean 15 minutos (igual que Mi cuenta); el mismo código no sirve dos veces.
     * Solo cuenta para el bloqueo quien ya puso bien la clave del panel (así nadie de afuera puede bloquear al dueño).
     */
    private fun checkCode(code: String, now: Long): CodeCheck { synchronized(lock) {
        val c = s.control
        val until = c.setting(K_LOCK)?.toLongOrNull() ?: 0
        if (until > now) return CodeCheck.Locked(until)
        val last = c.setting(K_STEP)?.toLongOrNull() ?: -1
        val step = Totp.verify(config.panelTotp, code, now, last)
        if (step != null) {
            c.setSetting(K_STEP, step.toString()); c.setSetting(K_TRIES, "0"); c.setSetting(K_LOCK, "0")
            return CodeCheck.Ok
        }
        val tries = (c.setting(K_TRIES)?.toIntOrNull() ?: 0) + 1
        if (tries >= 5) {
            val lockUntil = now + 15 * 60_000L
            c.setSetting(K_TRIES, "0"); c.setSetting(K_LOCK, lockUntil.toString())
            return CodeCheck.Wrong(lockUntil)
        }
        c.setSetting(K_TRIES, tries.toString())
        return CodeCheck.Wrong(null)
    } }

    // ---------- Cada pedido del panel ----------

    /**
     * Revisa cada pedido a /admin/v1: la dirección (PANEL_IPS), y la sesión del panel (que se renueva: va otra en el
     * encabezado X-Panel-Sesion) o la clave del panel (desde cualquier lugar sin la verificación; con ella, solo desde el
     * mismo servidor).
     */
    fun require(call: ApplicationCall) {
        checkIp(call)
        val now = clock()
        val t = call.bearer()
        if (t != null && t.contains('.')) {
            val c = Secure.verify(config.tokenSecret, t, now)?.takeIf { it.kind == KIND && Secure.same(it.device, generation) }
            if (c == null || c.user + MAX_MS <= now) throw ApiError(HttpStatusCode.Unauthorized, "La sesión del panel se cerró. Entra otra vez.", SESSION_CLOSED)
            val exp = minOf(now + IDLE_MS, c.user + MAX_MS)
            call.response.headers.append(HEADER, Secure.sign(config.tokenSecret, c.copy(exp = exp)))
            call.attributes.put(WHO, false)
            return
        }
        val good = config.adminToken.isNotBlank() && t != null && Secure.same(t, config.adminToken)
        if (good && (!twoFactor || isServer(call))) { call.attributes.put(WHO, isServer(call)); return }
        if (!failures.allow("admin:" + call.ip(), now)) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
        throw ApiError(HttpStatusCode.Unauthorized, "Clave incorrecta")
    }

    // ---------- Seguridad del panel (la tarjeta) ----------

    fun security(call: ApplicationCall): PanelSecurity = s.control.txOwn { c ->
        val last = c.q("SELECT cuando, lugar, detalle FROM panel_registro WHERE accion = ? ORDER BY cuando DESC LIMIT 1", LOGIN) {
            PanelLastLogin(it.getTimestamp(1).time, it.getString(2), it.getString(3))
        }.firstOrNull()
        val failed = c.q("SELECT count(*) FROM panel_registro WHERE accion = ? AND cuando > now() - interval '24 hours'", FAILED) { it.getInt(1) }.single()
        val log = c.q("SELECT cuando, accion, detalle, lugar FROM panel_registro WHERE accion <> ? ORDER BY cuando DESC, id DESC LIMIT 40", FAILED) {
            PanelLogRow(it.getTimestamp(1).time, it.getString(2), it.getString(3), it.getString(4))
        }
        PanelSecurity(twoFactor, ips, last, failed, log, (IDLE_MS / 60_000).toInt(), if (isServer(call)) "" else call.ip())
    }

    // ---------- Registro de lo que se hace ----------

    /** Lo que se va a anotar de este pedido (se busca antes, porque después puede ya no existir, p. ej. al borrar). */
    private data class Pending(val label: (VitrinaServer) -> String, val detail: String, val place: String)

    /**
     * Antes de atender un pedido que cambia algo (o baja un respaldo): prepara su línea del registro. Se escribe solo si
     * salió bien ([afterResponse]). Nunca lleva lo que se escribió (contraseñas, claves): solo qué se hizo y a quién.
     */
    fun beforeAction(call: ApplicationCall) {
        val method = call.request.httpMethod
        val path = call.request.path().removePrefix("/admin/v1")
        if (path == "/entrar" || path == "/sesion") return
        val label = labelFor(method, path) ?: return
        call.attributes.put(PENDING, Pending(label, browserOf(call), placeOf(call)))
    }

    fun afterResponse(call: ApplicationCall) {
        val p = call.attributes.getOrNull(PENDING) ?: return
        if (!call.attributes.contains(WHO)) return
        val status = call.response.status() ?: HttpStatusCode.OK
        if (status.value !in 200..299) return
        runCatching { s.seguridad.panelLog(p.label(s), p.detail, p.place) }
    }

    private fun bizName(id: Long?): String = id?.let { s.control.business(it)?.name } ?: "un negocio"
    private fun planName(id: String): String = s.control.plans().firstOrNull { it.id == id }?.name ?: id

    /** "Aprobó el pago de Tecno Celular", "Cambió el precio del plan Pro"… null = no se anota (solo mira). */
    private fun labelFor(method: HttpMethod, path: String): ((VitrinaServer) -> String)? {
        val parts = path.trim('/').split('/')
        fun num(i: Int) = parts.getOrNull(i)?.toLongOrNull()
        fun fixed(t: String): (VitrinaServer) -> String = { t }
        if (method == HttpMethod.Get) {
            return if (parts.size == 3 && parts[0] == "negocios" && parts[2] == "respaldo") fixed("Descargó el respaldo de ${bizName(num(1))}") else null
        }
        val p0 = parts.getOrNull(0); val p2 = parts.getOrNull(2)
        return when (p0) {
            "negocios" -> {
                val id = num(1); val name = bizName(id)
                when (p2) {
                    "plan" -> fixed("Cambió el plan de $name")
                    "pagado" -> fixed("Registró un pago de $name")
                    "prueba" -> fixed("Extendió la prueba de $name")
                    "suspender" -> { srv -> if (id != null && srv.control.business(id)?.suspended == true) "Suspendió a $name" else "Reactivó a $name" }
                    "borrar" -> fixed("Borró el negocio $name")
                    "nombre" -> fixed("Cambió el nombre de $name")
                    "datos" -> fixed("Editó los datos de $name")
                    "tipo" -> fixed("Cambió el tipo de negocio de $name")
                    "modulos" -> fixed("Cambió los módulos de $name")
                    "equipos" -> fixed("Quitó un equipo de $name")
                    "restaurar" -> fixed("Restauró una copia de $name")
                    else -> fixed("Hizo un cambio en $name")
                }
            }
            "cuentas" -> {
                val email = num(1)?.let { s.control.account(it)?.email } ?: "una cuenta"
                fixed(if (p2 == "restablecer") "Restableció la contraseña de $email" else "Hizo un cambio en la cuenta $email")
            }
            "planes" -> {
                val id = parts.getOrNull(1)
                if (id == null) fixed("Creó un plan") else {
                    val name = planName(id)
                    fixed(when (p2) {
                        "precios" -> "Cambió el precio del plan $name"
                        "limites" -> "Cambió los límites del plan $name"
                        "datos" -> "Cambió los datos del plan $name"
                        "modulos" -> "Cambió los módulos del plan $name"
                        else -> "Cambió el plan $name"
                    })
                }
            }
            "cobros" -> {
                val payId = num(1)
                val payBiz = payId?.let { s.control.payment(it)?.businessName } ?: ""
                when {
                    parts.getOrNull(1) == "auto" && parts.size == 2 -> { srv -> if (srv.autoRenew.on()) "Encendió el cobro automático" else "Apagó el cobro automático" }
                    parts.getOrNull(1) == "auto" && p2 != null && parts.getOrNull(3) == "reintentar" -> fixed("Reintentó el cobro automático de ${bizName(p2.toLongOrNull())}")
                    parts.getOrNull(1) == "auto" && p2 != null && parts.getOrNull(3) == "enlace" -> fixed("Envió el enlace de pago a ${bizName(p2.toLongOrNull())}")
                    parts.getOrNull(1) == "ajustes" -> fixed("Cambió los ajustes de cobro")
                    parts.getOrNull(1) == "tasa" -> fixed("Decidió la tasa del dólar")
                    p2 == "aprobar" -> fixed("Aprobó el pago de ${payBiz.ifBlank { "un negocio" }}")
                    p2 == "rechazar" -> fixed("Rechazó el pago de ${payBiz.ifBlank { "un negocio" }}")
                    p2 == "verificar" -> fixed("Preguntó al banco por el pago de ${payBiz.ifBlank { "un negocio" }}")
                    else -> fixed("Hizo un cambio en Cobros")
                }
            }
            "copias" -> fixed(if (parts.getOrNull(1) == "ahora") "Pidió hacer las copias ahora" else "Probó las copias fuera del servidor")
            "vigilancia" -> when (parts.getOrNull(1)) {
                "revisar", "caida" -> null // revisar no cambia nada; la caída la anota el vigía del servidor (sale en Vigilancia)
                "correo" -> fixed("Cambió el correo de las alertas")
                "avisos" -> fixed("Cambió qué alertas llegan por correo")
                "prueba" -> fixed("Envió un correo de prueba de las alertas")
                else -> fixed("Hizo un cambio en Vigilancia")
            }
            "errores" -> fixed("Marcó un error de la app como resuelto")
            "version-minima" -> fixed("Cambió la versión mínima de la app")
            "temporadas" -> fixed(if (p2 == "quitar") "Quitó una temporada" else "Guardó una temporada")
            else -> fixed("Hizo un cambio en el panel")
        }
    }

    companion object {
        const val KIND = "panel"
        const val IDLE_MS = 15 * 60_000L
        const val MAX_MS = 12 * 60 * 60_000L
        /** Encabezado con la sesión renovada (el panel la cambia por la que tenía). */
        const val HEADER = "X-Panel-Sesion"
        /** Código del error cuando la sesión se cerró por tiempo (el panel muestra el aviso de los 15 minutos). */
        const val SESSION_CLOSED = "panel_sesion_cerrada"
        const val LOGIN = "Entró al panel"
        const val FAILED = "Intento fallido de entrar"
        private const val K_STEP = "panel.2p.paso"
        private const val K_TRIES = "panel.2p.intentos"
        private const val K_LOCK = "panel.2p.bloqueado"
        /** true = la clave del panel desde el mismo servidor; false = sesión del panel. Solo existe si el pedido pasó la revisión. */
        private val WHO = AttributeKey<Boolean>("panel-quien")
        private val PENDING = AttributeKey<Pending>("panel-registro")

        /** PANEL_IPS: "1.2.3.4, 200.88.1.0/24" → la lista limpia. */
        fun parseIps(raw: String?): List<String> = raw.orEmpty().split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }

        /** [rule] es una dirección o un rango con /bits (IPv4 o IPv6). Sin buscar nombres en DNS. */
        fun ipMatches(rule: String, ip: String): Boolean {
            fun parse(s: String): ByteArray? {
                val t = s.trim().removePrefix("[").removeSuffix("]")
                if (t.isEmpty() || !(t.all { it.isDigit() || it == '.' } || (t.contains(':') && t.all { it.isLetterOrDigit() || it == ':' || it == '.' }))) return null
                return runCatching { InetAddress.getByName(t).address }.getOrNull()
            }
            val (base, bits) = rule.split('/', limit = 2).let { it[0] to it.getOrNull(1)?.toIntOrNull() }
            val a = parse(base) ?: return false
            val b = parse(ip) ?: return false
            if (a.size != b.size) return false
            val n = (bits ?: (a.size * 8)).coerceIn(0, a.size * 8)
            for (i in 0 until n) {
                val mask = 0x80 shr (i % 8)
                if ((a[i / 8].toInt() and mask) != (b[i / 8].toInt() and mask)) return false
            }
            return true
        }
    }
}

/** Anota en el registro del panel lo que se hizo (cuando salió bien). Va en route("/admin/v1"). */
internal fun panelAuditPlugin(s: VitrinaServer) = createRouteScopedPlugin("RegistroDelPanel") {
    onCall { call -> s.panelSeguro.beforeAction(call) }
    on(ResponseSent) { call -> s.panelSeguro.afterResponse(call) }
}

/** Entrar al panel, renovar la sesión y la tarjeta "Seguridad del panel". */
internal fun Route.panelSeguroRoutes(s: VitrinaServer, requireAdmin: (ApplicationCall) -> Unit) {
    // La pantalla de entrar pregunta si hace falta el código (sin la verificación encendida, solo se pide la clave).
    get("/entrar") { s.panelSeguro.checkIpPublic(call); call.respond(PanelLoginInfo(s.panelSeguro.twoFactor)) }
    post("/entrar") { call.respond(s.panelSeguro.login(call, call.receive<PanelLogin>())) }
    // El panel la llama mientras se está usando (sin pedir otra cosa), para que la sesión no se cierre en medio del trabajo.
    get("/sesion") { requireAdmin(call); call.respond(mapOf("ok" to "true")) }
    get("/seguridad") { requireAdmin(call); call.respond(s.panelSeguro.security(call)) }
}
