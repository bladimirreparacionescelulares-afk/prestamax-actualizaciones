package com.vitrinapos.server

import com.vitrinapos.net.*
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.AppInfo
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.CertCopy
import com.vitrinapos.data.CloudCert
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.RuleException
import com.vitrinapos.db.AppUser
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Change
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.origin
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.header
import io.ktor.server.request.host
import io.ktor.server.request.path
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.response.respondRedirect
import io.ktor.http.HttpMethod
import io.ktor.server.request.receiveParameters
import io.ktor.server.request.httpMethod
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.utils.io.toByteArray
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import java.io.File
import java.util.concurrent.ConcurrentHashMap

// ================= Configuración =================

data class Config(
    val databaseUrl: String,
    val dataDir: File,
    /** Firma de las sesiones (32 bytes o más). */
    val tokenSecret: ByteArray,
    /** Llave maestra (32 bytes) para cifrar el certificado de facturación de cada negocio. */
    val masterKey: ByteArray,
    /** Ficha del panel administrativo (solo el dueño de Vitrina POS). Vacía = panel apagado. */
    val adminToken: String,
    val trialPlan: String = "pro",
    val trialDays: Int = 14,
    /** Dirección pública de las reservas en línea (https://reservas.facturaprord.online). Vacía = api…/reservas. */
    val bookingUrl: String = "",
    /** Clave (base32) de la app de códigos del panel (vitrina-panel-2fa). Vacía = el panel entra solo con su clave, como antes. */
    val panelTotp: String = "",
    /** Direcciones desde donde se puede usar el panel (PANEL_IPS, vitrina-panel-ips). Vacía = cualquier lugar. */
    val panelIps: List<String> = emptyList(),
)

/** [code]: el código que va en la respuesta para que la app sepa qué error es sin leer el texto ([com.vitrinapos.net.ErrorCodes]). */
/** [method] y [email]: solo con el segundo paso ([ErrorCodes.TWO_STEP]); van en la respuesta para la pantalla "Escribe el código". */
open class ApiError(val status: HttpStatusCode, message: String, val code: String? = null, val method: String? = null, val email: String? = null) : RuntimeException(message)

// ================= Pedidos y respuestas =================


// Panel administrativo
@Serializable data class AdminBusiness(
    val id: Long, val name: String, val type: String, val accountId: Long, val email: String, val plan: String, val state: String,
    val trialUntil: Long?, val paidUntil: Long?, val devices: Int, val extras: List<String>, val suspended: Boolean,
    /** Precio mensual de cada módulo extra (centavos). */
    val extraPrices: Map<String, Long> = emptyMap(),
    /** Lo que ocupan sus fotos (bytes). */
    val photosBytes: Long = 0,
    // Para el panel: dueño, tamaño y uso.
    val ownerName: String = "", val branches: Int = 1, val users: Int = 0, val sales30: Long = 0, val sales30Count: Int = 0,
    val lastUse: Long? = null, val created: Long? = null,
    /** Cuándo se creó la cuenta del negocio (en la nube), su RNC y teléfono (de su configuración) y desde cuándo está suspendido. */
    val registered: Long? = null, val rnc: String = "", val phone: String = "", val suspendedSince: Long? = null,
    /** El plan del mismo nivel en cada familia (GENERAL, PHARMACY, CARWASH, SPA): el panel lo sugiere al cambiar el tipo. */
    val planFor: Map<String, String> = emptyMap(),
    /** WhatsApp del dueño y de dónde vino la cuenta ("web" = el formulario de la página). */
    val whatsapp: String = "", val origin: String = "",
    /** Si está suspendido, por qué: "pago" (falta de pago) u "otra". */
    val suspendedReason: String = "",
    // Facturación electrónica (2.4): si está activa, comprobantes por enviar o rechazados y vencimiento del certificado.
    val fiscalOn: Boolean = false, val fiscalEnv: String = "", val ecfPending: Int = 0, val ecfRejected: Int = 0, val ecfAccepted: Int = 0,
    val certHolder: String = "", val certUntil: Long? = null,
)
/**
 * Lo que la ficha del negocio en el panel carga aparte (no va en la lista de negocios): sus pagos, los errores de su app
 * sin resolver y el plan al que baja el día que termina lo pagado (cambio programado; "" = ninguno).
 */
@Serializable data class AdminBusinessFile(
    val payments: List<PaymentInfo>, val errors: List<AppErrorGroup>, val scheduledPlan: String = "", val scheduledFrom: Long? = null,
)

/** Facturación electrónica de un negocio, para el panel. */
internal class AdminFiscal(val on: Boolean, val env: String, val pending: Int, val rejected: Int, val accepted: Int, val holder: String, val until: Long?) {
    companion object {
        fun of(repo: Repository): AdminFiscal {
            val st = repo.settings.value
            // Se cuentan en la base (antes se cargaban todos los comprobantes con su XML para contarlos). Solo los del ambiente actual.
            val counts = repo.db.fiscalQueries.statusCounts(repo.fiscal.env.name).executeAsList().associate { it.status to it.n.toInt() }
            val cc = repo.fiscal.cloudCert
            return AdminFiscal(st.fiscalEnabled, st.fiscalEnv,
                (counts["SIGNED"] ?: 0) + (counts["SENT"] ?: 0) + (counts["ERROR"] ?: 0), (counts["REJECTED"] ?: 0) + (counts["REVIEW"] ?: 0),
                (counts["ACCEPTED"] ?: 0) + (counts["CONDITIONAL"] ?: 0), cc?.holder.orEmpty(), cc?.notAfter)
        }
    }
}
@Serializable data class PlanLimits(val maxDevices: Int, val maxUsers: Int, val maxBranches: Int, val maxPhotosMb: Int = -1)
@Serializable data class AlertEmail(val email: String)
@Serializable data class AlertKind(val kind: String, val on: Boolean)
@Serializable data class Outage(val from: Long, val to: Long)
@Serializable data class PlanModule(val module: String, val include: Boolean)
/** Un módulo para el editor de planes del panel: clave, nombre y si va siempre (no se puede quitar). */
@Serializable data class PlanChange(val plan: String)
/** El panel registra un pago: hasta cuándo queda pagado, cuántos meses y cuánto (months 0 = solo la fecha, como antes). */
@Serializable data class PaidUntil(val until: Long, val months: Int = 0, val amount: Long = 0)
@Serializable data class TrialDays(val days: Int)
/** Suspender (con la razón: "pago" = falta de pago, "otra") o reactivar. */
@Serializable data class Suspend(val suspended: Boolean, val reason: String = Suspension.OTHER)
@Serializable data class ModuleChange(val module: String, val add: Boolean, val monthly: Long = 0)
@Serializable data class PlanPrices(val monthly: Long, val yearly: Long)
@Serializable data class NewPlan(val name: String, val kind: String = "GENERAL")
@Serializable data class PlanData(val name: String, val description: String = "", val public: Boolean = true, val kind: String? = null, val recommended: Boolean? = null)
@Serializable data class TempPassword(val email: String, val temporaryPassword: String)
@Serializable data class AdminLogEntry(
    val action: String, val detail: String, val at: Long,
    /** En palabras para el panel (ver [PanelActivity]): qué se hizo, el detalle, el grupo (pagos, planes, negocios, servidor) y un ícono. */
    val text: String = "", val sub: String = "", val kind: String = "", val icon: String = "",
)

// ================= Servidor =================

@Serializable data class RestoreRequest(val day: String, val fromCloud: Boolean = false, val confirm: String = "")

class VitrinaServer(
    val config: Config, val control: ControlStore, val tenants: Tenants, val mailer: Mailer, val backups: Backups? = null,
    /** Pedidos que se atienden a la vez (ver [RequestPool]; las pruebas usan menos). */
    private val requestThreads: Int = 96,
) {
    private val log = LoggerFactory.getLogger("vitrina")
    /** Cuentas nuevas por dirección de internet en 24 horas (seguridad, fase 1): nadie llena el servidor de negocios falsos. */
    val signupDay = RateLimiter(SIGNUPS_PER_DAY, 24L * 3600 * 1000)

    /** Cobro del servicio (2.8). */
    val billing by lazy { Billing(this) }
    /** Cambiar de plan desde la app o desde "Mi cuenta" (subir, bajar programado, prueba). */
    val planChanges by lazy { PlanChanges(this) }
    /** Renovación automática del plan con la tarjeta guardada (Cobros 2). */
    val autoRenew by lazy { AutoRenew(this) }
    /** Tasa del dólar automática: cada mañana la lee y la pone en el panel y en los negocios con "Sola cada día". */
    val tasa by lazy { TasaAuto(this) }

    /** Set de pruebas de la certificación con la DGII. */
    val certTests by lazy { CertTestRunner(tenants) }
    /**
     * Servicios de afuera (bancos, correo, WhatsApp, DGII): cuántas llamadas a la vez, el corte cuando no contestan y las
     * filas de lo que sale aparte (incidente del 11/12). Vigilancia los muestra.
     */
    val salidas = Salidas().also { o ->
        o.forbidden = {
            when {
                control.inTransaction() -> "dentro de una transacción de la base central"
                tenants.holdsWriteLock() -> "con el candado de escritura de la base de un negocio"
                else -> null
            }
        }
    }

    /**
     * La DGII cuando se le pregunta desde un pedido ("Probar conexión"). El envío de los e-CF no pasa por aquí: corre en su
     * propio despachador de fondo (4 hilos, con esperas cada vez más largas si no contesta).
     */
    val dgiiGuard: Guard get() = salidas.guard("dgii", "DGII", 4, Salidas.DGII_DOWN, isDown = { e ->
        if (e is com.vitrinapos.fiscal.DgiiException) e.retry && (e.http == 0 || e.http >= 500) else Salidas.transportDown(e)
    })

    /** Trabajos de fondo que salen de un pedido y nadie tiene que esperar (recibos por WhatsApp, borrar una tarjeta en el banco). */
    val background = Fondo()

    /**
     * La fila de correos: todo correo del servidor sale por aquí, nunca esperando a Resend dentro del pedido. [mailer] es el
     * que de verdad envía (Resend, o solo el registro sin la llave).
     */
    /** Verificación en dos pasos, navegadores conocidos, dónde entraste y registro del panel (V33). */
    val seguridad: SeguridadCuenta by lazy { SeguridadCuenta(control, config.masterKey) }
    /** Seguridad del panel administrativo: clave + código, sesión de 15 minutos, direcciones y registro ([PanelSeguro]). */
    val panelSeguro: PanelSeguro by lazy { PanelSeguro(this) }
    val avisos: AvisosSeguridad by lazy { AvisosSeguridad(this) }

    /** Ciudad aproximada de quien pide (si el proxy de adelante la manda), para "Dónde has entrado" y los avisos. */
    fun placeOf(call: ApplicationCall): String =
        SeguridadCuenta.place(call.request.headers["cf-ipcity"], call.request.headers["cf-ipcountry"])

    val mail: MailQueue by lazy {
        MailQueue(mailer, MailStore(control, config.masterKey), salidas.guard("correo", "Correo (Resend)", 4, Salidas.MAIL_DOWN))
    }

    private val tiendaLazy = lazy { Tienda(this) }

    init {
        salidas.queue("correo") { mail.info() }
        salidas.queue("fondo") { background.info() }
        salidas.queue("avisos") { if (tiendaLazy.isInitialized()) tienda.avisos.info() else null }
        // Un servicio se acaba de cortar: aviso en Vigilancia (y por correo, si está encendido), sin detener a quien llamó.
        salidas.onOpen = { g -> background.run("aviso-servicio") { monitor.serviceDown(g.info()) } }
    }

    /** Cobros en línea con tarjeta (Azul, CardNET y práctica). Al aprobarse la renovación de una membresía, se registra (Cobros 2 · Parte B). */
    val pay by lazy {
        PayEngine(tenants, salidas).also { e ->
            e.onRenewalPaid = { repo, p, o -> memberAuto.onPaid(repo, p, o) }
            e.onFiadoPaid = { repo, p -> fiados.onlinePaid(repo, p) }
        }
    }
    /** Membresías que se cobran solas con la tarjeta que guardó el cliente (Cobros 2 · Parte B). */
    val memberAuto by lazy { MemberAutoPay(this) }
    /** Vitrina Pedidos: la página de cada negocio, las cuentas de los clientes, el directorio y "Tarjeta ahora". */
    val tienda by tiendaLazy
    /** Fiados de equipos (88): la página del cliente, sus pagos, los recordatorios y el recibo por correo. */
    val fiados by lazy { FiadoCloud(this) }
    /** WhatsApp automático (Meta WhatsApp Cloud API): los avisos por el número de WhatsApp Business de cada negocio. */
    val whatsapp by lazy { WhatsAppCloud(this) }
    /** Masajes: el recordatorio de la cita por WhatsApp automático y las respuestas con sus botones. */
    val citas by lazy { CitasWhatsApp(this) }

    /** Catálogo Vitrina: códigos de barras compartidos (Escanear y crear). */
    val catalog by lazy { CatalogoVitrina(this) }
    /** Catálogo en línea: la página …/c/<enlace> con los productos de cada negocio (solo para ver). */
    val catalogo by lazy { Catalogo(this) }

    /** Temporadas: los diseños de fechas especiales que se programan en el panel (se quitan solos). */
    val temporadas by lazy { Temporadas(this) }

    /** Vigilancia del servidor (2.7g). */
    val monitor by lazy { Monitor(this) }

    /** Vender y cobrar en caja: los pedidos que vencen se anulan solos. */
    val orderExpiry by lazy { OrderExpiry(tenants) }

    /** Hilos donde se atienden los pedidos (fuera de los hilos de red de Netty; incidente del 11/12). */
    val requests by lazy { RequestPool(requestThreads) }

    /** El servidor se está apagando: los equipos que esperan cambios (/v1/cambios) reciben su respuesta ya. */
    val stopping = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Datos para el volcado de hilos y el registro: conexiones a PostgreSQL, hilos de pedidos y bases abiertas. */
    fun diagnostics(): String = listOf(
        control.poolStats(), requests.stats(), "Bases de negocios abiertas: ${tenants.openCount()}",
        // Sin preguntar a la base (esto se escribe justo cuando la base puede estar trabada).
        "Filas: correo ${mail.info(withSaved = false).waiting} en memoria, fondo ${background.info().waiting}",
        "Servicios de afuera: " + salidas.services().joinToString { "${it.name} ${it.state} ${it.inFlight}/${it.max}" },
    ).joinToString("\n")

    /** La versión más nueva publicada de la app (las entregas de GitHub). Las pruebas la cambian. */
    var latestPublished: suspend () -> String? = { Sitio.latestVersion() }

    /** La última que se vio publicada (sin salir a buscarla). */
    @Volatile var latestSeen: String? = null
    fun latestKnown(): String? = latestSeen ?: Sitio.latestKnown

    /** Lo que ocupan las fotos de cada negocio (se cuenta una vez y se va sumando). */
    private val photoBytes = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    fun photosUsed(businessId: Long): Long = photoBytes.getOrPut(businessId) {
        tenants.dir(businessId).resolve("images").listFiles()?.sumOf { it.length() } ?: 0L
    }

    /** Guarda una foto si cabe en la cuota del plan (2.7g · C8). */
    fun savePhoto(businessId: Long, imagesDir: File, name: String, bytes: ByteArray) {
        val quota = (entitlements(businessId).plan.let { control.plan(it)?.maxPhotosMb } ?: 0).toLong() * 1024 * 1024
        val f = File(imagesDir, name)
        val old = if (f.exists()) f.length() else 0L
        val used = photosUsed(businessId)
        if (quota > 0 && used - old + bytes.size > quota)
            throw ApiError(HttpStatusCode.PayloadTooLarge, "Tu plan permite ${quota / (1024 * 1024)} MB de fotos y ya se usaron ${used / (1024 * 1024)} MB. Borra fotos que ya no uses o cambia de plan.")
        f.writeBytes(bytes)
        photoBytes[businessId] = used - old + bytes.size
    }

    /** Huella de un error: el mismo tipo en el mismo lugar del código es el mismo error. */
    fun errorFingerprint(e: AppErrorReport) = Secure.sha256(e.type.substringBefore(':').trim() + "|" + e.where.trim()).take(16)

    /** Errores que manda cada equipo (como mucho 60 por hora, por si un equipo entra en un ciclo de errores). */
    private val errorLimit = RateLimiter(60, 3_600_000L)
    fun recordErrors(business: Long, device: String, list: List<AppErrorReport>): Int {
        var n = 0
        for (e in list.take(20)) {
            if (e.type.isBlank() || !errorLimit.allow("err:$device")) continue
            control.addAppError(errorFingerprint(e), business, device, e); n++
        }
        return n
    }

    fun backupsOrFail(): Backups = backups ?: throw ApiError(HttpStatusCode.ServiceUnavailable, "Las copias no están activas en este servidor")

    fun entitlements(businessId: Long): Entitlements {
        val biz = control.business(businessId) ?: throw ApiError(HttpStatusCode.NotFound, "El negocio no existe")
        val sub = control.subscription(businessId)
        val plan = sub?.let { control.plan(it.planId) }
        val state = Rules.state(sub, biz.suspended, graceDays = billing.graceDays())
        val extras = control.extraModules(businessId)
        val modules = ((plan?.modules ?: listOf(Modules.SALES)) + extras).distinct().sorted()
        val until = sub?.let { maxOf(it.paidUntil ?: 0, it.trialUntil ?: 0) }?.takeIf { it > 0 }
        return Entitlements(plan?.id ?: "", plan?.name ?: "", state.name, until, modules, plan?.maxDevices ?: 1, plan?.maxUsers ?: 1, plan?.maxBranches ?: 1,
            extras = extras.distinct().sorted(), suspendedReason = if (biz.suspended) Suspension.reason(biz.suspendedReason) else "",
            suspendedSince = biz.suspendedSince.takeIf { biz.suspended },
            scheduledPlan = sub?.scheduledPlan.orEmpty(), scheduledPlanName = sub?.scheduledPlan?.let { control.plan(it)?.name }.orEmpty(),
            scheduledFrom = sub?.paidUntil.takeIf { sub?.scheduledPlan != null })
    }

    /**
     * Inicio del panel: lo que pagan cada mes los negocios al día (plan + extras) y cómo quedó el mes pasado.
     * Cada vez que se abre se anota la cifra del mes (ajuste "panel.mensual.AAAA-MM"): la del mes pasado es la última que vio.
     */
    fun panelHome(now: Long = System.currentTimeMillis()): PanelHome {
        val active = control.allBusinesses().filter { runCatching { entitlements(it.id).state }.getOrNull() == "ACTIVE" }
        val monthly = active.sumOf { runCatching { billing.amount(it.id, 1) }.getOrDefault(0L) }
        val today = java.time.ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), Tenants.ZONE)
        val key = { d: java.time.ZonedDateTime -> "panel.mensual.%04d-%02d".format(d.year, d.monthValue) }
        runCatching { if (control.setting(key(today)) != monthly.toString()) control.setSetting(key(today), monthly.toString()) }
        val prev = today.minusMonths(1)
        val monthStart = today.withDayOfMonth(1).toLocalDate().atStartOfDay(Tenants.ZONE)
        val prevStart = monthStart.minusMonths(1)
        val paid = control.paidSince(monthStart.toInstant().toEpochMilli()).first
        val paidPrev = control.paidSince(prevStart.toInstant().toEpochMilli()).first - paid
        val weekAgo = now - 7 * 86_400_000L
        val devices = control.allBusinesses().sumOf { b -> control.devices(b.id).count { !it.revoked && (it.lastUse ?: it.created) >= weekAgo } }
        return PanelHome(monthly, control.setting(key(prev))?.toLongOrNull(), PanelActivity.MONTH_NAMES[prev.monthValue - 1], active.size, paid, paidPrev, devices)
    }

    /** Envío a la DGII de todos los negocios (2.7d). Null en las pruebas que envían a mano. */
    var dispatcher: FiscalDispatcher? = null

    /** Compacta el registro de cambios de todos los negocios (cada noche, 2.7f). Devuelve cuántas filas quitó. */
    /** Modo ponchador (60): borra las fotos de las marcas de más de 90 días en todos los negocios (cada noche). */
    fun purgePunchPhotosAll(now: Long = System.currentTimeMillis()): Int = control.allBusinesses().filter { tenants.exists(it.id) }.sumOf { b ->
        runCatching { tenants.use(b.id) { com.vitrinapos.data.Ponchador.purgePhotos(it, now) } }.getOrDefault(0)
    }.also { if (it > 0) log.info("Fotos del ponchador borradas (más de 90 días): {}", it) }

    fun compactAll(): Long = control.allBusinesses().filter { tenants.exists(it.id) }.sumOf { b ->
        runCatching { tenants.use(b.id) { it.compactChangeLog() } }.getOrDefault(0L)
    }.also { if (it > 0) log.info("Registro de cambios compactado: {} filas menos", it) }

    /** Un negocio tuvo movimiento: si tiene facturación electrónica, su envío a la DGII se atiende en la próxima vuelta. */
    fun fiscalPoke(businessId: Long) { dispatcher?.poke(businessId) }

    /**
     * Al arrancar: anota los negocios con facturación electrónica para que el despachador los revise (sin abrirlos todos a la vez)
     * y arranca el despachador.
     */
    /**
     * Una sola vez (al llegar el plan Farmacia): los negocios que ya usaban medicamentos o seguros sin ese plan
     * los conservan como módulo extra sin costo, para no cortarles nada. Desde el panel se pasan al plan Farmacia.
     */
    fun grandfatherPharmacy() {
        if (control.setting(PHARMA_DONE) == "1") return
        control.allBusinesses().filter { tenants.exists(it.id) }.forEach { b ->
            runCatching {
                val st = tenants.use(b.id) { it.currentSettings() }
                val mods = entitlements(b.id).modules
                if (st.modPharma && Modules.PHARMA !in mods) control.addExtraModule(b.id, Modules.PHARMA, 0)
                if (st.modInsurance && Modules.INSURANCE !in mods) control.addExtraModule(b.id, Modules.INSURANCE, 0)
            }.onFailure { log.warn("No se pudo revisar farmacia en el negocio {}: {}", b.id, it.message) }
        }
        control.setSetting(PHARMA_DONE, "1")
    }

    fun startFiscal() {
        val d = dispatcher ?: FiscalDispatcher(tenants, { id -> runCatching { Modules.FISCAL in entitlements(id).modules }.getOrDefault(false) }).also { dispatcher = it }
        markFiscalBusinesses()
        control.allBusinesses().filter { tenants.exists(it.id) }.forEach { b ->
            runCatching { if (Modules.FISCAL in entitlements(b.id).modules) tenants.use(b.id) { syncReceptor(b.id) } }
        }
        d.start()
    }

    /** Anota todos los negocios con facturación electrónica: el despachador revisa cada uno (también lo vencido, una vez al día). */
    fun markFiscalBusinesses() {
        control.allBusinesses().filter { tenants.exists(it.id) }.forEach { b ->
            runCatching { if (Modules.FISCAL in entitlements(b.id).modules) tenants.markFiscal(b.id) }
        }
    }

    /** Anota el RNC de la facturación del negocio para recibir facturas (si nadie más lo tiene). */
    fun syncReceptor(businessId: Long) {
        val rnc = tenants.repo(businessId).settings.value.fiscalRnc.filter(Char::isDigit)
        if (rnc.length == 9 || rnc.length == 11) control.setReceptor(rnc, businessId)?.let { log.warn("El RNC {} del negocio {} ya lo tiene el negocio {}", rnc, businessId, it) }
    }

    fun epoch(repo: Repository): String = repo.metaGet("epoch") ?: Secure.token(9).also { repo.metaPut("epoch", it) }

    /** Crea la cuenta, el negocio (con su base, sus módulos y el administrador) y, si se pide, autoriza el equipo. */
    suspend fun signup(r: SignupRequest): DeviceCredentials? {
        val businessId = createFromSignup(r)
        return if (r.deviceName.isNotBlank()) registerDevice(businessId, r.deviceName, r.platform, false) else null
    }

    /** Crea la cuenta y su primer negocio (con la prueba gratis); devuelve el negocio. Lo usan la app y la página web. */
    /** [fitPlan]: la página web, si el plan tocado en los precios no es de su tipo de negocio, usa el recomendado de su tipo. */
    suspend fun createFromSignup(r: SignupRequest, fitPlan: Boolean = false): Long {
        val email = r.email.trim().lowercase()
        if (!EMAIL.matches(email)) throw ApiError(HttpStatusCode.BadRequest, "Escribe un correo válido")
        Secure.passwordProblem(r.password)?.let { throw ApiError(HttpStatusCode.BadRequest, it) }
        if (r.name.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu nombre")
        if (r.businessName.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe el nombre del negocio")
        if (!r.ownerPin.matches(Regex("\\d{4,6}"))) throw ApiError(HttpStatusCode.BadRequest, "El PIN lleva de 4 a 6 números")
        if (control.accountByEmail(email) != null) throw ApiError(HttpStatusCode.Conflict, "Ya hay una cuenta con ese correo. Entra o recupera la contraseña.")
        val type = BusinessType.of(r.businessType)
        val plan = chosenPlan(r.plan.takeUnless { fitPlan && !planFits(it, type) } ?: "", type)
        val (accountId, businessId) = control.createAccount(email, Secure.hashPassword(r.password), r.name, r.businessName, type?.name ?: "", plan, config.trialDays, periodOf(r.period))
        seedBusiness(businessId, r.businessName, type, r.name, r.ownerPin, plan)
        // Si no hay planes de su tipo (el panel los ocultó todos), entra a un plan general y su módulo va como extra.
        val chosen = control.plan(plan)
        val planModules = chosen?.modules.orEmpty()
        if (chosen?.kind == PlanKinds.GENERAL) for ((wanted, module) in listOf(type?.carwash to Modules.CARWASH, type?.spa to Modules.SPA, type?.pharma to Modules.PHARMA, type?.insurance to Modules.INSURANCE)) {
            if (wanted == true && module !in planModules) control.addExtraModule(businessId, module, control.setting("extra.precio.$module")?.toLongOrNull() ?: 0)
        }
        log.info("Cuenta nueva {} · negocio {}", accountId, businessId)
        return businessId
    }

    /** Planes que se ofrecen al crear la cuenta. */
    fun publicPlans() = PublicPlans(config.trialDays, control.plans().filter { it.public }.map {
        // Lo que se nombra de cada plan (página, registro): solo lo que le corresponde a su tipo de negocio (la regla única).
        PublicPlan(it.id, it.name, it.description, it.monthly, it.yearly, it.maxDevices, it.maxUsers, it.maxBranches,
            com.vitrinapos.data.BusinessFeatures.planIncludes(com.vitrinapos.data.BusinessType.of(it.kind), it.modules - Modules.retired), it.kind, it.recommended)
    })

    private fun periodOf(p: String) = if (p == "anual") "anual" else "mensual"

    /**
     * El plan que eligió al crear la cuenta: tiene que estar en la lista que se ofrece y ser de su tipo de negocio
     * (una farmacia, un lavadero o un centro de masajes, solo los suyos). Sin elegir: el recomendado de su tipo.
     */
    private fun planFits(id: String, type: BusinessType?): Boolean = control.plan(id)?.kind?.let { it == PlanKinds.of(type?.name) } ?: true

    private fun chosenPlan(id: String, type: BusinessType?): String {
        val kind = PlanKinds.of(type?.name)
        val offered = control.plans().filter { it.public }
        if (id.isBlank()) {
            if (kind == PlanKinds.GENERAL) return config.trialPlan
            val own = offered.filter { it.kind == kind }
            return (own.firstOrNull { it.recommended } ?: own.firstOrNull())?.id ?: config.trialPlan
        }
        val p = offered.firstOrNull { it.id == id } ?: throw ApiError(HttpStatusCode.BadRequest, "Ese plan ya no está disponible. Elige otro.")
        if (p.kind != kind && offered.any { it.kind == kind })
            throw ApiError(HttpStatusCode.BadRequest, "El plan ${p.name} no es para ${type?.title?.lowercase() ?: "este tipo de negocio"}. Elige uno de sus planes.")
        return p.id
    }

    /**
     * Prepara la base de un negocio nuevo: módulos según el tipo y el plan, datos básicos y el administrador con su PIN.
     * Así llega configurado: un centro de masajes, o quien elige un plan con Centro de masajes, ya lo tiene encendido.
     */
    private suspend fun seedBusiness(businessId: Long, businessName: String, type: BusinessType?, ownerName: String, ownerPin: String, planId: String) {
        val repo = tenants.repo(businessId)
        val base = AppSettings().copy(businessName = businessName.trim(), currencySymbol = "RD$", onboarded = true)
        // El mismo cálculo que al cambiar el tipo desde el panel (ver typedSettings); por ser nuevo, además lo que el tipo
        // trae solo al empezar (los puntos para clientes del supermercado).
        repo.saveSettings(typedSettings(type?.applyNew(base) ?: base, type, control.plan(planId)))
        repo.saveUser(null, ownerName.trim(), ownerPin, Roles.ADMIN, true)
    }

    /** Se le vendió o activó un módulo desde el panel: en la app aparece encendido, sin que el cliente lo busque en Configuración. */
    fun switchOnModule(businessId: Long, module: String) {
        val key = MODULE_SETTING[module] ?: return
        runCatching { tenants.use(businessId) { it.applyLocal(Op.SaveSettings(mapOf(key to "true")), "Administración", "Nube") } }
    }

    /**
     * Negocios donde la cuenta trabaja como empleado (negocio → usuario), solo si su usuario sigue activo y entra al
     * programa: a un empleado desactivado su correo no le abre el negocio en ningún equipo.
     */
    fun activeMemberships(accountId: Long): Map<Long, Long> = control.memberships(accountId).filter { (biz, user) -> memberCanEnter(biz, user) }

    /** El usuario de un empleado con correo puede entrar (existe, está activo y usa el programa). */
    fun memberCanEnter(businessId: Long, userId: Long): Boolean = runCatching {
        tenants.repo(businessId).db.appUserQueries.selectById(userId).executeAsOneOrNull()?.let { com.vitrinapos.data.Hr.canEnter(it) } == true
    }.getOrDefault(false)

    /** Los negocios de la cuenta: los suyos (dueño) y donde trabaja como empleado. */
    fun businessChoices(acc: Account): List<BusinessChoice> {
        val own = control.businessesOf(acc.id)
        val member = activeMemberships(acc.id).keys.filter { id -> own.none { it.id == id } }.mapNotNull { control.business(it) }
        return (own.map { it to "Dueño" } + member.map { it to "Empleado" }).map { (b, role) ->
            val e = entitlements(b.id)
            BusinessChoice(b.id, b.name, e.planName, e.state, control.activeDeviceCount(b.id), role = role)
        }
    }

    /**
     * El negocio al que entra la cuenta en un equipo: uno suyo o uno donde trabaja.
     * Devuelve el negocio y, si es empleado, su usuario (el equipo queda solo para él).
     */
    fun accessibleBusiness(acc: Account, requested: Long?): Pair<Business, Long?> {
        val own = control.businessesOf(acc.id)
        val member = activeMemberships(acc.id)
        requested?.let { id ->
            own.firstOrNull { it.id == id }?.let { return it to null }
            member[id]?.let { u -> return (control.business(id) ?: throw ApiError(HttpStatusCode.NotFound, "El negocio no existe")) to u }
            throw ApiError(HttpStatusCode.Forbidden, "Esta cuenta no tiene acceso a ese negocio")
        }
        own.firstOrNull()?.let { return it to null }
        member.entries.firstOrNull()?.let { (id, u) -> return control.business(id)!! to u }
        throw ApiError(HttpStatusCode.NotFound, "Esta cuenta no tiene negocios")
    }

    /** Sucursales donde puede trabajar un empleado (todas si no tiene asignadas o es administrador). */
    fun branchesFor(businessId: Long, memberUser: Long?): List<BranchInfo> {
        val all = branchesOf(businessId)
        val u = memberUser?.let { tenants.repo(businessId).db.appUserQueries.selectById(it).executeAsOneOrNull() } ?: return all
        val mine = u.branches.split(',').mapNotNull { it.trim().toLongOrNull() }
        return if (u.role == Roles.ADMIN || mine.isEmpty()) all else all.filter { it.id in mine }
    }

    /** Otro negocio con la misma cuenta; autoriza este equipo en él. */
    suspend fun newBusiness(r: NewBusinessRequest, call: ApplicationCall? = null): DeviceCredentials {
        val acc = checkOwner(r.email, r.password, call)
        secondStep(acc, r.code, r.backup, r.ticket, call)
        if (r.businessName.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe el nombre del negocio")
        if (r.ownerName.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe tu nombre")
        if (!r.ownerPin.matches(Regex("\\d{4,6}"))) throw ApiError(HttpStatusCode.BadRequest, "El PIN lleva de 4 a 6 números")
        if (control.businessesOf(acc.id).size >= MAX_BUSINESSES) throw ApiError(HttpStatusCode.Forbidden, "Esta cuenta ya tiene $MAX_BUSINESSES negocios")
        val type = BusinessType.of(r.businessType)
        val plan = chosenPlan(r.plan, type)
        val id = control.createBusiness(acc.id, r.businessName, type?.name ?: "", plan, config.trialDays, periodOf(r.period))
        seedBusiness(id, r.businessName, type, r.ownerName, r.ownerPin, plan)
        log.info("Negocio nuevo {} para la cuenta {}", id, acc.id)
        val creds = registerDevice(id, r.deviceName, r.platform, acc.mustChange)
        if (call != null) newDeviceNotice(acc, creds.deviceId, r.deviceName, r.platform, call)
        return creds
    }

    /**
     * Un equipo nuevo entró con el correo del dueño: queda en "Dónde has entrado" de Mi cuenta y le llega el correo de aviso
     * (maqueta S5, no se puede apagar) con "No fui yo", que quita ese equipo.
     */
    fun newDeviceNotice(acc: Account, deviceId: String, deviceName: String, platform: String, call: ApplicationCall) {
        runCatching {
            val name = deviceName.trim().take(40).ifBlank { "Equipo" }
            val where = placeOf(call)
            seguridad.logAccess(acc.id, "app", "App en ${platform.trim().ifBlank { "un equipo" }} · $name", where)
            avisos.newDevice(acc.id, deviceId, name, where, call.siteOrigin())
        }.onFailure { log.warn("No se pudo avisar el equipo nuevo de la cuenta {}", acc.id, it) }
    }

    /** Sucursales activas del negocio. */
    fun branchesOf(businessId: Long): List<BranchInfo> =
        tenants.repo(businessId).db.branchQueries.selectAll().executeAsList().filter { it.active == 1L }.map { BranchInfo(it.id, it.name, it.address) }

    fun registerDevice(businessId: Long, name: String, platform: String, mustChange: Boolean, branchId: Long? = null, memberUser: Long? = null): DeviceCredentials {
        val ent = entitlements(businessId)
        if (control.activeDeviceCount(businessId) >= ent.maxDevices)
            throw ApiError(HttpStatusCode.Forbidden, "Tu plan permite ${ent.maxDevices} ${if (ent.maxDevices == 1) "equipo" else "equipos"}. Quita uno en Más → Equipos o cambia de plan.",
                com.vitrinapos.net.ErrorCodes.DEVICE_LIMIT)
        val id = "eq_" + Secure.token(9)
        val secret = Secure.token(32)
        // La sucursal pedida, si existe y está activa; si no, la Principal.
        val allowed = branchesFor(businessId, memberUser)
        val branch = branchId?.takeIf { b -> allowed.any { it.id == b } } ?: allowed.firstOrNull()?.id ?: MAIN_BRANCH
        control.addDevice(id, businessId, name.trim().ifBlank { "Equipo" }, platform, Secure.sha256(secret), branch, memberUser)
        return DeviceCredentials(id, secret, businessId, control.business(businessId)!!.name, mustChange, memberUser)
    }

    /**
     * Correo y contraseña del dueño, con bloqueo por intentos. Con [call], una contraseña mala queda en "Dónde has entrado"
     * de Mi cuenta como intento fallido (y el bloqueo, cuando llega); sin él, como antes.
     */
    fun checkOwner(email: String, password: String, call: ApplicationCall? = null): Account {
        val (acc, hash) = control.accountByEmail(email) ?: run {
            Secure.checkPassword(DUMMY_HASH, password) // mismo tiempo de respuesta aunque no exista
            throw ApiError(HttpStatusCode.Unauthorized, "Correo o contraseña incorrectos")
        }
        control.lockedUntil(acc.id)?.let { throw ApiError(HttpStatusCode.Locked, "Demasiados intentos. Vuelve a intentar en 15 minutos o recupera la contraseña.") }
        if (!Secure.checkPassword(hash, password)) {
            control.loginFailed(acc.id)
            if (call != null) runCatching {
                val who = SeguridadCuenta.browserName(call.request.headers["User-Agent"])
                val where = placeOf(call)
                seguridad.logAccess(acc.id, "fallido", who, where)
                if (control.lockedUntil(acc.id) != null) seguridad.logAccess(acc.id, "bloqueo", who, where)
            }.onFailure { log.warn("No se pudo anotar el intento fallido de la cuenta {}", acc.id, it) }
            throw ApiError(HttpStatusCode.Unauthorized, "Correo o contraseña incorrectos")
        }
        control.loginOk(acc.id)
        return acc
    }

    /**
     * El segundo paso al entrar con el correo del dueño en la app (maqueta S6), después de [checkOwner]. Sin la verificación
     * encendida no hace nada (igual que siempre). Con ella: un pase vigente ([ticket]) basta; si no, hace falta el código de
     * la app, del correo o uno de respaldo ([backup]). Sin código: 401 con [ErrorCodes.TWO_STEP] (y, si es por correo, se
     * manda uno, no más de uno cada 45 s). Con un código bueno, la respuesta lleva un pase de 10 minutos en
     * [SecondStep.HEADER] para los pedidos que siguen del mismo ingreso.
     */
    fun secondStep(acc: Account, code: String, backup: Boolean, ticket: String, call: ApplicationCall?) {
        if (!seguridad.active(acc.id)) return
        if (ticket.isNotBlank() && stepTicketOk(acc.id, ticket)) return
        val input = code.trim()
        if (input.isEmpty()) {
            val method = seguridad.method(acc.id)
            if (method == "correo") seguridad.newEmailCode(acc.id)?.let { c ->
                mail.send(acc.email, "Tu código para entrar a Vitrina POS: $c",
                    (if (acc.name.isBlank()) "Hola:" else "Hola ${acc.name}:") +
                        "\n\nTu código para entrar a Vitrina POS: $c. Vence en 10 minutos. Si no fuiste tú, cambia tu contraseña.\n\n" +
                        "Nunca te pediremos tu contraseña ni tus códigos por correo ni por WhatsApp.\n— Vitrina POS")
            }
            throw ApiError(HttpStatusCode.Unauthorized, SecondStep.OLD_APP, ErrorCodes.TWO_STEP, method, maskEmail(acc.email))
        }
        when (val r = seguridad.verify(acc.id, input, backup)) {
            is SeguridadCuenta.Check.Ok -> call?.response?.headers?.append(SecondStep.HEADER, stepTicket(acc.id))
            is SeguridadCuenta.Check.Wrong -> throw ApiError(HttpStatusCode.Unauthorized,
                "El código no es correcto. " + if (r.left == 1) "Te queda 1 intento." else "Te quedan ${r.left} intentos.", ErrorCodes.TWO_STEP_WRONG)
            is SeguridadCuenta.Check.Locked -> throw ApiError(HttpStatusCode.Locked, "Demasiados intentos con el código. Vuelve a intentar en 15 minutos.", ErrorCodes.TWO_STEP_LOCKED)
        }
    }

    /** El pase del segundo paso: 10 minutos, de esa cuenta y con la misma contraseña (si la cambian, deja de valer). */
    fun stepTicket(accountId: Long, now: Long = System.currentTimeMillis()): String =
        Secure.sign(config.tokenSecret, Claims(STEP_KIND, 0, device = ownerPrint(accountId), account = accountId, exp = now + 10 * 60_000L))

    fun stepTicketOk(accountId: Long, ticket: String): Boolean =
        Secure.verify(config.tokenSecret, ticket)?.let { it.kind == STEP_KIND && it.account == accountId && Secure.same(it.device, ownerPrint(accountId)) } == true

    /** Huella de la contraseña que va en la sesión del dueño: si la contraseña cambia (o se recupera), la sesión deja de valer. */
    fun ownerPrint(accountId: Long): String = control.passwordHashOf(accountId)?.let { Secure.sha256("dueño|$it").take(16) } ?: ""

    /** La sesión del dueño sigue valiendo: es de una cuenta que existe y con la misma contraseña de cuando entró. */
    fun ownerValid(c: Claims): Boolean =
        c.kind == "dueño" && c.account > 0 && c.device.isNotEmpty() && Secure.same(c.device, ownerPrint(c.account))

    fun ownerToken(accountId: Long, business: Long, exp: Long): String =
        Secure.sign(config.tokenSecret, Claims("dueño", business, device = ownerPrint(accountId), account = accountId, exp = exp))

    fun businessFor(acc: Account, requested: Long?): Business {
        val list = control.businessesOf(acc.id)
        return (requested?.let { id -> list.firstOrNull { it.id == id } } ?: list.firstOrNull())
            ?: throw ApiError(HttpStatusCode.NotFound, "Esta cuenta no tiene negocios")
    }

    companion object {
        /** Módulo del plan → interruptor en Configuración → Módulos de la app. */
        private val MODULE_SETTING = mapOf(Modules.SPA to "modSpa", Modules.CARWASH to "modCarwash", Modules.WORKSHOP to "modTaller", Modules.IMEI to "modImei",
            Modules.VARIANTS to "modVariants", Modules.QUOTES to "modQuotes", Modules.LABELS to "modLabels",
            Modules.PHARMA to "modPharma", Modules.INSURANCE to "modInsurance", Modules.FIADOS to "modFiados")
        private const val PHARMA_DONE = "migrado.farmacia"
        private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]{2,}$")
        fun isEmail(s: String) = EMAIL.matches(s)
        private val DUMMY_HASH = Secure.hashPassword("no-existe-123")
        const val DEVICE_TTL = 60 * 60_000L
        const val USER_TTL = 8 * 60 * 60_000L
        const val OWNER_TTL = 30 * 60_000L
        const val MAX_BUSINESSES = 10
        private const val STEP_KIND = "paso2"

        /** "eldxxxxxx@gmail.com" → "eld•••••@gmail.com" (lo que se ve en la pantalla del código). */
        fun maskEmail(email: String): String {
            val at = email.indexOf('@')
            if (at <= 0) return email
            val user = email.substring(0, at)
            val keep = when { user.length <= 2 -> 1; user.length <= 4 -> 2; else -> 3 }
            return user.take(keep) + "•".repeat((user.length - keep).coerceIn(3, 5)) + email.substring(at)
        }
    }
}

/** Límite simple de pedidos por minuto (inicio de sesión, recuperar contraseña). */
class RateLimiter(private val perMinute: Int, private val windowMs: Long = 60_000) {
    private val hits = ConcurrentHashMap<String, ArrayDeque<Long>>()
    private val calls = java.util.concurrent.atomic.AtomicLong()
    fun allow(key: String, now: Long = System.currentTimeMillis()): Boolean {
        // Cada tanto se olvidan las llaves viejas (correos, IP): si no, la memoria crece sin fin.
        if (calls.incrementAndGet() % 500 == 0L || hits.size > 20_000)
            hits.entries.removeIf { (_, q) -> synchronized(q) { q.isEmpty() || now - q.last() > windowMs } }
        val q = hits.getOrPut(key) { ArrayDeque() }
        synchronized(q) {
            while (q.isNotEmpty() && now - q.first() > windowMs) q.removeFirst()
            if (q.size >= perMinute) return false
            q.addLast(now)
            return true
        }
    }

    /** Ya no queda cupo para [key] (sin gastar un intento). */
    fun full(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val q = hits[key] ?: return false
        synchronized(q) {
            while (q.isNotEmpty() && now - q.first() > windowMs) q.removeFirst()
            return q.size >= perMinute
        }
    }
}

/**
 * La IP de quien pide. Solo se cree a X-Forwarded-For si el pedido llega del proxy del mismo servidor (Caddy):
 * si el puerto queda abierto directo, cualquiera podría inventarse otra IP para saltarse los límites.
 */
/** El módulo del plan que hace falta para encender cada parte en Configuración. */
private val SETTING_MODULE = mapOf("modSpa" to Modules.SPA, "modCarwash" to Modules.CARWASH, "modPharma" to Modules.PHARMA,
    "modInsurance" to Modules.INSURANCE, "modTaller" to Modules.WORKSHOP, "modImei" to Modules.IMEI, "modVariants" to Modules.VARIANTS,
    "ordersOn" to Modules.ORDERS, "areasOn" to Modules.AREAS, "modFiados" to Modules.FIADOS)

/** La dirección para el registro, con los pedazos que parecen claves (16 o más letras/números) tapados. */
internal fun maskPath(path: String): String = path.split('/').joinToString("/") { seg ->
    if (seg.length >= 16 && seg.all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '.' || it == '=' }) seg.take(3) + "…" else seg
}

/** Cuentas nuevas por dirección de internet en 24 horas. */
const val SIGNUPS_PER_DAY = 10

/** Tamaño máximo de lo que se recibe, por ruta (seguridad, fase 1). */
internal object BodyLimits {
    private const val MB = 1024L * 1024
    /** Lo común (operaciones, formularios, comprobantes con foto en base64): de sobra para lo normal. */
    const val DEFAULT = 40 * MB
    fun max(path: String): Long = when {
        path == "/v1/migrar" -> 520 * MB
        path == "/v1/tv/medios" -> (com.vitrinapos.data.CustomerTv.MAX_TOTAL_MB + 10) * MB
        else -> DEFAULT
    }
    /** Rutas que leen por partes con su propio tope: aceptan pedidos sin tamaño declarado. */
    fun streams(path: String) = path == "/v1/migrar" || path == "/v1/tv/medios" || path.startsWith("/v1/fotos/") || path.startsWith("/dgii/")
}

/** Formularios públicos (sin sesión) que solo llevan unos pocos datos. */
private val PUBLIC_FORMS = listOf("/v1/cuentas", "/v1/sesion/", "/v1/contrasena", "/sitio/registro", "/cuenta/api/entrar", "/reservas/", "/v1/tarjeta-socio/", "/v1/tienda/", "/v1/clientes/")

internal fun ApplicationCall.ip(): String {
    val direct = request.origin.remoteHost
    val local = direct == "127.0.0.1" || direct == "::1" || direct == "0:0:0:0:0:0:0:1" || direct == "localhost"
    return if (local) request.header("X-Forwarded-For")?.substringBefore(',')?.trim()?.takeIf { it.isNotBlank() } ?: direct else direct
}

internal fun ApplicationCall.bearer(): String? = request.header("Authorization")?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotBlank() }

/** Equipo autorizado que hace el pedido. */
internal data class DeviceCtx(val claims: Claims, val device: Device)

internal fun VitrinaServer.device(call: ApplicationCall): DeviceCtx {
    val c = call.bearer()?.let { Secure.verify(config.tokenSecret, it) }?.takeIf { it.kind == "eq" }
        ?: throw ApiError(HttpStatusCode.Unauthorized, "La sesión del equipo venció: vuelve a conectarte")
    val d = control.device(c.device)?.takeIf { !it.revoked && it.businessId == c.business }
        ?: throw ApiError(HttpStatusCode.Unauthorized, "Este equipo ya no tiene acceso")
    return DeviceCtx(c, d)
}

/** Usuario que entró con su PIN en ese equipo (null si el negocio no tiene usuarios). */
internal fun VitrinaServer.user(call: ApplicationCall, ctx: DeviceCtx, repo: Repository): AppUser? {
    val token = call.request.header("X-Usuario")
    val c = token?.let { Secure.verify(config.tokenSecret, it) }?.takeIf { it.kind == "us" && it.device == ctx.device.id && it.business == ctx.claims.business }
    if (c != null) return repo.db.appUserQueries.selectById(c.user).executeAsOneOrNull()?.takeIf { com.vitrinapos.data.Hr.canEnter(it) }
        ?: throw ApiError(HttpStatusCode.Unauthorized, "Tu usuario ya no está activo")
    return null
}

/** Quien maneja las membresías que se cobran solas: un usuario que cobra (o el negocio sin usuarios), con el módulo en su plan. */
private fun VitrinaServer.memberAutoUser(call: ApplicationCall, ctx: DeviceCtx, repo: Repository, biz: Long): AppUser? {
    val ent = entitlements(biz)
    if (Modules.MEMBERSHIPS !in ent.modules) throw ApiError(HttpStatusCode.Forbidden, "Tu plan no incluye el módulo de membresías")
    if (PlanState.valueOf(ent.state) in setOf(PlanState.READ_ONLY, PlanState.SUSPENDED)) throw ApiError(HttpStatusCode.PaymentRequired, "El plan venció: renueva para seguir cobrando")
    val u = user(call, ctx, repo)
    val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
    if (users.isNotEmpty() && (u == null || OpRules.permissionFor(Op.SetAutoPay(0, true))!!.none { Rules.can(u, it) }))
        throw ApiError(HttpStatusCode.Forbidden, "No tienes permiso para cobros de membresías")
    return u
}

/** Falta la sesión del usuario en la nube (venció): la app la renueva con el PIN o lo vuelve a pedir (lleva la palabra "PIN"). */
internal const val NEED_PIN = "Entra con tu PIN para continuar"

/** Quien puede administrar el negocio: el dueño con su correo o un usuario con permiso de Usuarios. */
private fun VitrinaServer.manager(call: ApplicationCall): Long {
    val c = call.bearer()?.let { Secure.verify(config.tokenSecret, it) } ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo")
    if (c.kind == "dueño") { if (!ownerValid(c)) throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo"); return c.business }
    val ctx = device(call)
    val repo = tenants.repo(ctx.claims.business)
    val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
    val u = user(call, ctx, repo)
    if (users.isEmpty() || (u != null && (Rules.can(u, Permission.USERS) || Rules.can(u, Permission.NETWORK)))) return ctx.claims.business
    // Sin la sesión del usuario (venció y el equipo no la renovó) no se sabe quién es: se pide el PIN, no "solo el administrador".
    if (u == null) throw ApiError(HttpStatusCode.Unauthorized, NEED_PIN)
    throw ApiError(HttpStatusCode.Forbidden, "Solo el administrador maneja los equipos")
}

/** Quien maneja la facturación: el dueño con su correo o un usuario con permiso de facturación electrónica. Devuelve negocio y nombre. */
private fun VitrinaServer.fiscalManager(call: ApplicationCall): Pair<Long, String> {
    val c = call.bearer()?.let { Secure.verify(config.tokenSecret, it) } ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo")
    val (biz, who) = if (c.kind == "dueño") { if (!ownerValid(c)) throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo"); c.business to "Dueño" } else {
        val ctx = device(call)
        val repo = tenants.repo(ctx.claims.business)
        val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
        val u = user(call, ctx, repo)
        if (users.isNotEmpty() && u == null) throw ApiError(HttpStatusCode.Unauthorized, NEED_PIN)
        if (users.isNotEmpty() && !Rules.can(u!!, Permission.FISCAL))
            throw ApiError(HttpStatusCode.Forbidden, "Solo quien maneja la facturación electrónica puede hacer esto")
        ctx.claims.business to (u?.name ?: "Dueño")
    }
    requireFiscalModule(biz)
    return biz to who
}

/** Dirección del sitio como la ve el navegador (https, o http en esta misma máquina para las pruebas). */
fun ApplicationCall.siteOrigin(): String {
    val host = request.host()
    val local = host == "localhost" || host.startsWith("127.") || host == "0.0.0.0"
    val port = request.local.serverPort.takeIf { local && it != 80 && it != 443 }
    return (if (local) "http://" else "https://") + host + (port?.let { ":$it" } ?: "")
}

/** Quien cambia la configuración del negocio: el dueño con su correo o un usuario con permiso de Configuración. */
private fun VitrinaServer.settingsManager(call: ApplicationCall): Pair<Long, String> {
    val c = call.bearer()?.let { Secure.verify(config.tokenSecret, it) } ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo")
    if (c.kind == "dueño") { if (!ownerValid(c)) throw ApiError(HttpStatusCode.Unauthorized, "Entra de nuevo"); return c.business to "Dueño" }
    val ctx = device(call)
    val repo = tenants.repo(ctx.claims.business)
    val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
    val u = user(call, ctx, repo)
    if (users.isNotEmpty() && u == null) throw ApiError(HttpStatusCode.Unauthorized, NEED_PIN)
    if (users.isNotEmpty() && !Rules.can(u!!, Permission.SETTINGS))
        throw ApiError(HttpStatusCode.Forbidden, "Solo quien maneja la configuración puede conectar cobros")
    return ctx.claims.business to (u?.name ?: "Dueño")
}

private fun VitrinaServer.requireFiscalModule(businessId: Long) {
    if (Modules.FISCAL !in entitlements(businessId).modules) throw ApiError(HttpStatusCode.Forbidden, "Tu plan no incluye la facturación electrónica")
}

/** Sesión del panel (o la clave desde el mismo servidor), PANEL_IPS y el límite de intentos por dirección: ver [PanelSeguro]. */
private fun VitrinaServer.requireAdmin(call: ApplicationCall) = panelSeguro.require(call)

private val IMAGE_NAME = Regex("[A-Za-z0-9_.-]{1,80}")

/** 426: esta versión de la app es vieja y hay que actualizarla (no está entre los que hacen que la app deshaga su cola). */
private val UPGRADE_REQUIRED = HttpStatusCode(com.vitrinapos.data.MinVersion.CODE, "Upgrade Required")

fun Application.vitrinaApi(s: VitrinaServer) {
    val log = LoggerFactory.getLogger("api")
    val loginLimit = RateLimiter(10)
    val mailLimit = RateLimiter(3)
    /** El aviso de "sin conexión libre" sale en el registro a lo más 6 veces por minuto (no lo llena si dura). */
    val busyLog = RateLimiter(6)

    // Cada pedido se atiende en los hilos de pedidos, nunca en los de red de Netty (incidente del 11/12: con uno o dos
    // hilos de red, un pedido trabado en la base o en un banco dejaba sin respuesta a todos). /salud se queda en el hilo
    // de red a propósito: es liviano (no toca ninguna base) y así dice si el motor de red sigue vivo.
    intercept(io.ktor.server.application.ApplicationCallPipeline.Setup) {
        if (call.request.path() == "/salud") proceed()
        else kotlinx.coroutines.withContext(s.requests.dispatcher) { proceed() }
    }
    install(ContentNegotiation) { json(Json(Op.json) { explicitNulls = false }) }
    install(CallLogging) {
        level = Level.INFO
        filter { !it.request.path().startsWith("/salud") }
        // Seguridad (fase 1): el registro no guarda los enlaces secretos (pago del plan, tarjeta, fiado, carnet, "No fui yo"):
        // los pedazos largos de la dirección salen tapados.
        format { call -> "${call.response.status()}: ${call.request.httpMethod.value} - ${maskPath(call.request.path())}" }
    }
    // Los formularios públicos (crear cuenta, entrar, reservar) son pequeños: un pedido enorme se corta antes de leerlo.
    intercept(io.ktor.server.application.ApplicationCallPipeline.Plugins) {
        val path = call.request.path()
        // HSTS: el navegador que ya entró una vez usa siempre HTTPS (aunque escriban "http://" o un Wi-Fi trampa lo cambie).
        // Un año; no en esta misma máquina (las pruebas y el equipo principal del local hablan por http).
        val host = call.request.host()
        if (host != "localhost" && !host.startsWith("127.") && host != "0.0.0.0" && !host.first().isDigit())
            call.response.headers.append("Strict-Transport-Security", "max-age=31536000; includeSubDomains")
        // Tope de tamaño para todo pedido con cuerpo (seguridad, fase 1): uno de varios GB ya no llena la memoria y tumba a
        // todos los negocios. Sin tamaño declarado (por partes) solo se aceptan las subidas que se leen con tope.
        val m = call.request.httpMethod
        if (m == io.ktor.http.HttpMethod.Post || m == io.ktor.http.HttpMethod.Put || m == io.ktor.http.HttpMethod.Patch) {
            val len = call.request.header(io.ktor.http.HttpHeaders.ContentLength)?.toLongOrNull()
            val chunked = call.request.header(io.ktor.http.HttpHeaders.TransferEncoding) != null
            val tooBig = len != null && len > BodyLimits.max(path)
            if (tooBig || (len == null && chunked && !BodyLimits.streams(path))) {
                call.respond(if (tooBig) HttpStatusCode.PayloadTooLarge else HttpStatusCode.LengthRequired, ErrorBody(error = "Pedido demasiado grande"))
                finish(); return@intercept
            }
        }
        if (call.request.httpMethod == io.ktor.http.HttpMethod.Post && PUBLIC_FORMS.any { path.startsWith(it) } && !path.endsWith("/comprobante")) {
            val len = call.request.header(io.ktor.http.HttpHeaders.ContentLength)?.toLongOrNull()
            if (len == null || len > 64 * 1024) {
                call.respond(if (len == null) HttpStatusCode.LengthRequired else HttpStatusCode.PayloadTooLarge, ErrorBody(error = "Pedido demasiado grande"))
                finish(); return@intercept
            }
        }
    }
    install(StatusPages) {
        exception<ApiError> { call, e ->
            // Un servicio de afuera cortado: se puede volver a intentar en un minuto.
            if (e is ServiceDown) call.response.headers.append(io.ktor.http.HttpHeaders.RetryAfter, "60")
            call.respond(e.status, ErrorBody(error = e.message ?: "Error", code = e.code, method = e.method, email = e.email))
        }
        exception<RuleException> { call, e -> call.respond(HttpStatusCode.UnprocessableEntity, ErrorBody(error = e.message ?: "No se pudo")) }
        exception<IllegalStateException> { call, e -> call.respond(HttpStatusCode.UnprocessableEntity, ErrorBody(error = e.message ?: "No se pudo")) }
        // Un número mal escrito en la dirección no debe mostrar detalles internos.
        exception<NumberFormatException> { call, _ -> call.respond(HttpStatusCode.BadRequest, ErrorBody(error = "Pedido no válido")) }
        exception<IllegalArgumentException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorBody(error = e.message ?: "Pedido no válido")) }
        // No hubo una conexión libre a la base central a tiempo: "ocupado" (el equipo reintenta) en vez de quedarse esperando.
        exception<java.sql.SQLTransientConnectionException> { call, e ->
            if (busyLog.allow("ocupado")) log.warn("Sin conexión libre a PostgreSQL en {}: {}. {}", call.request.path(), e.message, s.diagnostics())
            call.response.headers.append(io.ktor.http.HttpHeaders.RetryAfter, "5")
            call.respond(HttpStatusCode.ServiceUnavailable, ErrorBody(error = "El servidor está muy ocupado en este momento. Inténtalo otra vez en unos segundos."))
        }
        exception<Throwable> { call, e ->
            log.error("Error en {}", call.request.path(), e)
            call.respond(HttpStatusCode.InternalServerError, ErrorBody(error = "Error en el servidor. Inténtalo de nuevo."))
        }
    }

    val receptor = ReceptorService(s)
    val reservas = Reservas(s)
    val tv = PantallaTv(s)
    val tienda = s.tienda
    routing {
        // Reservas en línea: la página pública de cada negocio.
        reservasRoutes(s, reservas)
        // Vitrina Pedidos (fase 1): la página de pedidos de cada negocio (…/t/<enlace>).
        tiendaRoutes(tienda)
        // Catálogo en línea: la página …/c/<enlace> con los productos del negocio (para compartir por WhatsApp o con un QR).
        catalogoEnLineaRoutes(s.catalogo)
        // La app Vitrina Pedidos para Android: /.well-known/assetlinks.json (Chrome la abre sin barra de dirección).
        appPedidosRoutes()
        // Pantalla para los clientes (farmacia): la página de la TV (dirección/tv + código).
        pantallaRoutes(tv)
        // Fiados de equipos (88): la página del cliente con sus cuotas (dirección/fiado/<negocio>.<firma>/<F-0012>.<firma>).
        fiadoRoutes(s.fiados)
        // La página web pública de Vitrina POS (planes, descargas, términos, privacidad y reembolsos).
        sitioRoutes(s, loginLimit)
        // "Mi cuenta" en la página: el dueño maneja su plan, pagos, equipos y usuarios con el correo de la app (Cuenta.kt).
        cuentaRoutes(s, loginLimit)
        // Plantillas de productos por tipo de negocio (la app las carga; la página las ofrece en Excel).
        plantillasRoutes()
        // La Guía de uso (/guia y /guia/imprimir), en cualquier dominio como la página.
        guiaRoutes()
        // Servicios de receptor electrónico que pide la DGII (2.4b), uno por RNC.
        receptorRoutes(receptor)
        // ================= Panel web administrativo (solo para el dueño de Vitrina POS) =================
        // Página y archivos del panel; los datos los pide a /admin/v1 con la clave del panel.
        // Se puede instalar como app (PWA): manifiesto, íconos y un service worker que guarda SOLO los archivos de la página
        // (nunca lo que responde /admin/v1). La versión del servidor va en los enlaces y en el nombre de la caché del worker,
        // así después de vitrina-actualizar se ve lo nuevo.
        val panelFiles = mapOf("" to ContentType.Text.Html, "app.js" to ContentType.Application.JavaScript, "app.css" to ContentType.Text.CSS,
            "sw.js" to ContentType.Application.JavaScript, "manifest.webmanifest" to ContentType("application", "manifest+json"),
            "icon-192.png" to ContentType.Image.PNG, "icon-512.png" to ContentType.Image.PNG, "icon-maskable-512.png" to ContentType.Image.PNG,
            "nunito-sans.woff2" to ContentType("font", "woff2"))
        val panelText = setOf("", "app.js", "app.css", "sw.js", "manifest.webmanifest")
        suspend fun ApplicationCall.panel(name: String) {
            val type = panelFiles[name] ?: return respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
            val res = javaClass.getResource("/panel/" + name.ifBlank { "index.html" }) ?: return respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
            // blob: para ver la foto del comprobante (se baja con la clave del panel y se muestra desde la memoria).
            // manifest-src y worker-src: instalar el panel como app.
            response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; font-src 'self'; connect-src 'self'; manifest-src 'self'; worker-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
            response.headers.append("X-Content-Type-Options", "nosniff")
            response.headers.append("Referrer-Policy", "no-referrer")
            if (name in panelText) {
                // La página y el worker se piden siempre al servidor (no-store); el worker guarda su propia copia para abrir sin internet.
                response.headers.append("Cache-Control", "no-store")
                if (name == "sw.js") response.headers.append("Service-Worker-Allowed", "/panel/")
                respondText(res.readText().replace("{{VERSION}}", AppInfo.VERSION), type)
            } else {
                response.headers.append("Cache-Control", "public, max-age=86400")
                respondBytes(res.readBytes(), type)
            }
        }
        get("/panel") { call.panel("") }
        get("/panel/") { call.panel("") }
        get("/panel/{archivo}") { call.panel(call.parameters["archivo"].orEmpty()) }

        get("/salud") { call.respond(mapOf("ok" to "true", "version" to AppInfo.VERSION)) }

        route("/v1") {
            reservasApi(s, reservas)
            tiendaApi(tienda)
            avisosApi(tienda.avisos)
            // Vitrina Pedidos (fase 2): las cuentas de los clientes.
            clientesApi(tienda.clientes)
            pantallaApi(s, tv)
            fiadoApi(s.fiados) { reservas.baseUrl(it.request.host()) }
            // WhatsApp automático: la pantalla de Configuración, "Recordar" y el webhook de Meta de cada negocio.
            whatsappApi(s) { s.settingsManager(it) }
            // Masajes: cómo van los recordatorios de las citas por WhatsApp (la lista "Mañana").
            citasWhatsappApi(s)
            catalogoApi(s)
            catalogoEnLineaApi(s.catalogo)
            // Temporadas (diseños de fechas especiales): público y liviano, lo piden la app y Vitrina Pedidos.
            temporadasApi(s)
            // Página del pago del plan (abre el navegador del dueño) y la vuelta del banco o de PayPal.
            get("/pago-plan/{pago}") {
                val pg = s.billing.page(call.parameters["pago"]!!, call.siteOrigin(), call.ip())
                call.response.headers.append("Cache-Control", "no-store")
                call.response.headers.append("Referrer-Policy", "no-referrer")
                if (pg.redirect != null) return@get call.respondRedirect(pg.redirect, permanent = false)
                call.response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self' ${PayEngine.FORM_HOSTS}")
                call.respondText(pg.html!!, ContentType.Text.Html)
            }
            suspend fun ApplicationCall.planBack() {
                val params = HashMap<String, String>()
                request.queryParameters.entries().forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
                if (request.httpMethod == HttpMethod.Post) runCatching { receiveParameters() }.getOrNull()?.entries()?.forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
                response.headers.append("Cache-Control", "no-store")
                response.headers.append("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'")
                respondText(s.billing.back(parameters["pago"]!!, parameters["res"]!!, params), ContentType.Text.Html)
            }
            // El dueño tocó Pagar en "Pagar tu plan": con o sin "Guardar la tarjeta y renovar sola".
            post("/pago-plan/{pago}/ir") {
                val form = runCatching { call.receiveParameters() }.getOrNull()
                val pg = s.billing.go(call.parameters["pago"]!!, call.siteOrigin(), call.ip(), form?.get("guardar") == "1")
                call.response.headers.append("Cache-Control", "no-store")
                call.response.headers.append("Referrer-Policy", "no-referrer")
                if (pg.redirect != null) return@post call.respondRedirect(pg.redirect, permanent = false)
                call.response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self' ${PayEngine.FORM_HOSTS}")
                call.respondText(pg.html!!, ContentType.Text.Html)
            }
            get("/pago-plan/{pago}/{res}") { call.planBack() }
            post("/pago-plan/{pago}/{res}") { call.planBack() }
            // "Cambiar tarjeta" (Cobros 2): guardar otra tarjeta sin cobrar. La página, el paso al banco y la vuelta.
            suspend fun ApplicationCall.cardHtml(html: String) {
                response.headers.append("Cache-Control", "no-store")
                response.headers.append("Referrer-Policy", "no-referrer")
                response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self' ${PayEngine.FORM_HOSTS}")
                respondText(html, ContentType.Text.Html)
            }
            get("/tarjeta-plan/{tok}") { call.cardHtml(s.billing.cardPage(call.parameters["tok"]!!)) }
            post("/tarjeta-plan/{tok}/ir") {
                val form = runCatching { call.receiveParameters() }.getOrNull()
                call.cardHtml(s.billing.cardGo(call.parameters["tok"]!!, call.siteOrigin(), call.ip(), form?.get("acepto") == "1"))
            }
            suspend fun ApplicationCall.cardBack() {
                val params = HashMap<String, String>()
                request.queryParameters.entries().forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
                if (request.httpMethod == HttpMethod.Post) runCatching { receiveParameters() }.getOrNull()?.entries()?.forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
                response.headers.append("Cache-Control", "no-store")
                response.headers.append("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'")
                respondText(s.billing.cardBack(parameters["tok"]!!, parameters["res"]!!, params), ContentType.Text.Html)
            }
            get("/tarjeta-plan/{tok}/{res}") { call.cardBack() }
            post("/tarjeta-plan/{tok}/{res}") { call.cardBack() }
            // ---------- Membresías que se cobran solas (Cobros 2 · Parte B): la página del enlace que recibe el cliente ----------
            get("/tarjeta-socio/{code}") { call.cardHtml(s.memberAuto.page(call.parameters["code"]!!, call.ip())) }
            post("/tarjeta-socio/{code}/ir") {
                val form = runCatching { call.receiveParameters() }.getOrNull()
                val pg = s.memberAuto.go(call.parameters["code"]!!, form?.get("accion").orEmpty(), form?.get("guardar") == "1", call.siteOrigin(), call.ip())
                if (pg.redirect != null) { call.response.headers.append("Cache-Control", "no-store"); return@post call.respondRedirect(pg.redirect, permanent = false) }
                call.cardHtml(pg.html!!)
            }
            get("/tarjeta-socio/{code}/listo") { call.cardHtml(s.memberAuto.done(call.parameters["code"]!!, call.request.queryParameters["pago"].orEmpty())) }
            suspend fun ApplicationCall.memberSaveBack() {
                val params = HashMap<String, String>()
                request.queryParameters.entries().forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
                if (request.httpMethod == HttpMethod.Post) runCatching { receiveParameters() }.getOrNull()?.entries()?.forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
                cardHtml(s.memberAuto.saveBack(parameters["code"]!!, parameters["res"]!!, params))
            }
            get("/tarjeta-socio/{code}/vuelta/{res}") { call.memberSaveBack() }
            post("/tarjeta-socio/{code}/vuelta/{res}") { call.memberSaveBack() }
            // ---------- Cuenta ----------
            // Planes para elegir al crear la cuenta (público: no lleva datos de nadie).
            get("/planes") { call.respond(s.publicPlans()) }
            // Versión mínima obligatoria (también va con los cambios): pedido liviano, sin sesión. Lo piden también los
            // equipos sin nube (al abrir y cada pocas horas): se puede guardar unos minutos en el camino, así no pesa.
            get("/version-minima") {
                call.response.headers.append("Cache-Control", "public, max-age=300")
                call.respond(s.minVersionInfo() ?: MinVersionInfo())
            }
            post("/cuentas") {
                if (!loginLimit.allow("alta:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                if (!s.signupDay.allow("alta:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Se crearon demasiadas cuentas desde esta conexión hoy. Inténtalo mañana o escríbenos.")
                val creds = s.signup(call.receive())
                call.respond(HttpStatusCode.Created, creds ?: Message(message = "Cuenta creada"))
            }
            post("/sesion/equipo") {
                // El dueño autoriza este equipo con su correo y contraseña.
                val r = call.receive<LoginRequest>()
                if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                val acc = s.checkOwner(r.email, r.password, call)
                // Con la verificación en dos pasos encendida, también el código (maqueta S6).
                s.secondStep(acc, r.code, r.backup, r.ticket, call)
                val (biz, member) = s.accessibleBusiness(acc, r.businessId)
                val creds = s.registerDevice(biz.id, r.deviceName, r.platform, acc.mustChange, r.branchId, member)
                s.newDeviceNotice(acc, creds.deviceId, r.deviceName, r.platform, call)
                call.respond(creds)
            }
            // "Quitar un equipo" en la pantalla de entrar, cuando el plan llegó a su límite (Cuenta.kt).
            sesionEquiposRoutes(s, loginLimit)
            post("/sesion/negocios") {
                // Los negocios de la cuenta, para que el equipo elija con cuál trabajar.
                val r = call.receive<AccountRequest>()
                if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                // Solo la lista para elegir (no da acceso): el código se pide al autorizar el equipo (/sesion/equipo).
                call.respond(s.businessChoices(s.checkOwner(r.email, r.password, call)))
            }
            post("/sesion/verificar") {
                // Solo el segundo paso (antes de "Cambiar de negocio", que primero cierra la sesión de este equipo).
                val r = call.receive<AccountRequest>()
                if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                val acc = s.checkOwner(r.email, r.password, call)
                s.secondStep(acc, r.code, r.backup, r.ticket, call)
                call.respond(Message(message = "Listo"))
            }
            post("/sesion/sucursales") {
                // Las sucursales de un negocio, para elegir en cuál está el equipo antes de autorizarlo.
                val r = call.receive<BranchesRequest>()
                if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                val acc = s.checkOwner(r.email, r.password, call)
                val (biz, member) = s.accessibleBusiness(acc, r.businessId)
                call.respond(s.branchesFor(biz.id, member))
            }
            post("/negocios") {
                // Otro negocio con la misma cuenta.
                if (!loginLimit.allow("alta:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                call.respond(HttpStatusCode.Created, s.newBusiness(call.receive(), call))
            }
            post("/sesion/salir") {
                // "Cerrar sesión de la cuenta": el equipo se da de baja y deja de contar en el plan.
                val ctx = s.device(call)
                // Lo mismo que "Quitar" en Mi cuenta (ver removeDevice): deja de contar, se anota y se anulan sus e-NCF reservados.
                s.removeDevice(ctx.claims.business, ctx.device.id, "Cerró la sesión de la cuenta en el equipo", ctx.device.name, where = ctx.device.name)
                call.respond(Message(message = "Sesión cerrada"))
            }
            post("/invitaciones/aceptar") {
                // El empleado activa su acceso con el código del correo y su contraseña; este equipo queda autorizado.
                val r = call.receive<AcceptInviteRequest>()
                if (!loginLimit.allow("codigo:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                val email = r.email.trim().lowercase()
                val inv = s.control.findInvite(email) { id, hash -> Secure.same(hash, Secure.sha256("$id:${r.code.trim()}")) }
                    ?: throw ApiError(HttpStatusCode.BadRequest, "El código no es correcto o ya venció. Pide otra invitación al administrador.")
                val (inviteId, biz, userId) = inv
                val user = s.tenants.repo(biz).db.appUserQueries.selectById(userId).executeAsOneOrNull()?.takeIf { com.vitrinapos.data.Hr.canEnter(it) }
                    ?: throw ApiError(HttpStatusCode.Forbidden, "Tu usuario en ese negocio está desactivado o no tiene entrada al programa")
                // Con cuenta: su misma contraseña. Sin cuenta: se crea con la contraseña nueva.
                // Una cuenta que ya existía, con la verificación en dos pasos: también su código.
                val acc = if (s.control.accountByEmail(email) != null) s.checkOwner(email, r.password, call).also { s.secondStep(it, r.stepCode, r.stepBackup, r.ticket, call) } else {
                    // Empleados invitados: siguen con 8 o más (los 10 son para el dueño).
                    Secure.passwordProblem(r.password, 8)?.let { throw ApiError(HttpStatusCode.BadRequest, it) }
                    s.control.createMemberAccount(email, Secure.hashPassword(r.password), user.name)
                    s.control.accountByEmail(email)!!.first
                }
                s.control.activateMember(inviteId, acc.id)
                s.tenants.repo(biz).applyLocal(Op.LogEvent("Activó su acceso con correo", "${user.name} · $email"), user.name, r.deviceName.ifBlank { "Equipo" })
                call.respond(s.registerDevice(biz, r.deviceName, r.platform, false, null, userId))
            }
            post("/sesion/ficha") {
                // El equipo pide su ficha de 1 hora con su llave.
                val r = call.receive<TokenRequest>()
                val (d, hash) = s.control.deviceSecretHash(r.deviceId) ?: throw ApiError(HttpStatusCode.Unauthorized, "Este equipo no está autorizado")
                if (d.revoked || !Secure.same(Secure.sha256(r.deviceSecret), hash)) throw ApiError(HttpStatusCode.Unauthorized, "Este equipo ya no tiene acceso")
                // El celular de un empleado desactivado no trabaja (si lo reactivan, vuelve a funcionar sin hacer nada).
                d.memberUserId?.let { m -> if (!s.memberCanEnter(d.businessId, m)) throw ApiError(HttpStatusCode.Unauthorized, "Tu usuario en este negocio está desactivado. Pídele al administrador que te reactive.") }
                // La versión de la app de este equipo (la dice en cada llamada): el panel cuenta los equipos por versión.
                s.control.touchDevice(d.id, com.vitrinapos.data.MinVersion.fromUserAgent(call.request.header("User-Agent")))
                val exp = System.currentTimeMillis() + VitrinaServer.DEVICE_TTL
                val repo = s.tenants.repo(d.businessId)
                call.respond(TokenResponse(Secure.sign(s.config.tokenSecret, Claims("eq", d.businessId, d.id, exp = exp)), exp, s.epoch(repo), s.entitlements(d.businessId), d.name, d.branchId))
            }
            post("/sesion/usuario") {
                // Un empleado entra con su PIN en un equipo autorizado.
                val ctx = s.device(call)
                val r = call.receive<UserLoginRequest>()
                val repo = s.tenants.repo(ctx.claims.business)
                val u = repo.db.appUserQueries.selectById(r.userId).executeAsOneOrNull()?.takeIf { it.active == 1L }
                    ?: throw ApiError(HttpStatusCode.NotFound, "Ese usuario no existe o está desactivado")
                // Recursos Humanos: un empleado sin entrada al programa no tiene PIN ni puede entrar.
                if (u.usesApp == 0L) throw ApiError(HttpStatusCode.Forbidden, "${u.name} no tiene entrada al programa")
                // El celular propio de un empleado solo lo usa ese empleado.
                ctx.device.memberUserId?.let { m -> if (m != u.id) throw ApiError(HttpStatusCode.Forbidden, "Este equipo es personal: solo entra su dueño") }
                when (val res = repo.pinAttempt(u, r.pin, true)) {
                    is Repository.PinResult.Ok -> {
                        com.vitrinapos.data.SellerCheck.noteLogin(repo, ctx.device.id, u.id)
                        val exp = System.currentTimeMillis() + VitrinaServer.USER_TTL
                        call.respond(UserTokenResponse(Secure.sign(s.config.tokenSecret, Claims("us", ctx.claims.business, ctx.device.id, user = u.id, exp = exp)), exp, u.name, u.role))
                    }
                    is Repository.PinResult.Wrong -> throw ApiError(HttpStatusCode.Unauthorized, "PIN incorrecto. Te quedan ${res.attemptsLeft} intentos.")
                    is Repository.PinResult.Locked -> throw ApiError(HttpStatusCode.Locked, "Demasiados intentos con este usuario. Espera unos minutos.")
                }
            }
            post("/sesion/dueno") {
                val r = call.receive<OwnerLoginRequest>()
                if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                val acc = s.checkOwner(r.email, r.password, call)
                s.secondStep(acc, r.code, r.backup, r.ticket, call)
                val biz = s.businessFor(acc, r.businessId)
                val exp = System.currentTimeMillis() + VitrinaServer.OWNER_TTL
                call.respond(OwnerTokenResponse(s.ownerToken(acc.id, biz.id, exp), exp, biz.id, acc.mustChange))
            }

            // ---------- Contraseña ----------
            post("/contrasena/olvide") {
                val r = call.receive<ForgotRequest>()
                if (!mailLimit.allow("correo:" + call.ip()) || !mailLimit.allow("correo:" + r.email.trim().lowercase()))
                    throw ApiError(HttpStatusCode.TooManyRequests, "Ya pediste un código. Espera un minuto.")
                s.control.accountByEmail(r.email)?.first?.let { acc ->
                    val code = Secure.digits(6)
                    // Pasado el tope del día no se manda otro (la respuesta es la misma: no dice nada de la cuenta).
                    if (s.control.addResetCode(acc.id, Secure.sha256("${acc.id}:$code"), 30)) s.mail.send(acc.email, "Tu código para Vitrina POS: $code",
                        "Hola ${acc.name}:\n\nTu código para cambiar la contraseña de Vitrina POS es $code. Vence en 30 minutos.\n\nSi no lo pediste, ignora este correo: tu contraseña no cambia.")
                }
                // La misma respuesta exista o no la cuenta.
                call.respond(Message(message = "Si el correo tiene una cuenta, te llegó un código de 6 números."))
            }
            post("/contrasena/restablecer") {
                val r = call.receive<ResetRequest>()
                if (!loginLimit.allow("codigo:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                Secure.passwordProblem(r.newPassword)?.let { throw ApiError(HttpStatusCode.BadRequest, it) }
                val acc = s.control.accountByEmail(r.email)?.first
                if (acc == null || !s.control.useResetCode(acc.id, Secure.sha256("${acc.id}:${r.code.trim()}")))
                    throw ApiError(HttpStatusCode.BadRequest, "El código no es correcto o ya venció")
                s.control.setPassword(acc.id, Secure.hashPassword(r.newPassword), false)
                s.seguridad.untrustBrowsers(acc.id)
                s.avisos.passwordChanged(acc.id, "Olvidé mi contraseña (código del correo)", s.placeOf(call), call.siteOrigin())
                call.respond(Message(message = "Contraseña cambiada"))
            }
            post("/contrasena/cambiar") {
                val r = call.receive<ChangePasswordRequest>()
                if (!loginLimit.allow("login:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un minuto.")
                val acc = s.checkOwner(r.email, r.oldPassword, call)
                Secure.passwordProblem(r.newPassword)?.let { throw ApiError(HttpStatusCode.BadRequest, it) }
                s.secondStep(acc, r.code, r.backup, r.ticket, call)
                s.control.setPassword(acc.id, Secure.hashPassword(r.newPassword), false)
                // Ningún navegador queda de confianza y le llega el aviso (con "No fui yo").
                runCatching {
                    s.seguridad.untrustBrowsers(acc.id)
                    s.avisos.passwordChanged(acc.id, "La app · " + r.deviceName.trim().take(60).ifBlank { "la app" }, s.placeOf(call), call.siteOrigin())
                }.onFailure { log.warn("No se pudo avisar el cambio de contraseña de la cuenta {}", acc.id, it) }
                call.respond(Message(message = "Contraseña cambiada"))
            }

            // ---------- Plan ----------
            get("/plan") { val ctx = s.device(call); call.respond(s.entitlements(ctx.claims.business)) }

            // ---------- Operaciones y cambios ----------
            post("/operaciones") {
                val ctx = s.device(call)
                val r = call.receive<OpRequest>()
                val biz = ctx.claims.business
                val ent = s.entitlements(biz)
                val state = PlanState.valueOf(ent.state)
                val repo = s.tenants.repo(biz)
                // Lo que ya se aplicó (el equipo lo reenvía porque no supo la respuesta) se contesta igual, antes de revisar
                // plan o permisos: si no, el equipo lo deshace aunque la nube sí lo guardó.
                r.opId.takeIf { it.isNotBlank() }?.let { repo.appliedResult(it) }?.let { previous ->
                    val orphan = repo.voidOrphan(r.op)
                    if (orphan.isNotBlank()) s.fiscalPoke(biz)
                    call.respond(ApiResponse(result = Json.parseToJsonElement(previous), last = repo.maxSeq(), orphanEncf = orphan)); return@post
                }
                // Versión mínima obligatoria: desde la fecha, una versión vieja no cobra ni guarda (426: la app no deshace su cola
                // con este código; lo hecho sin internet entra igual, ver versionBlock).
                s.versionBlock(call.request.header("User-Agent"), r.op)?.let { throw ApiError(UPGRADE_REQUIRED, it) }
                // Una venta hecha sin internet ya ocurrió (se cobró): entra aunque el plan haya vencido mientras tanto. Lo mismo la
                // entrega del taller y el cobro de un fiado hechos sin internet.
                val offlineSale = com.vitrinapos.data.OfflineQueue.alreadyCharged(r.op) && r.op !is Op.ReceiveCreditPayment
                if ((state == PlanState.READ_ONLY || state == PlanState.SUSPENDED) && !Rules.allowedReadOnly(r.op) && !offlineSale)
                    throw ApiError(HttpStatusCode.PaymentRequired,
                        if (state == PlanState.SUSPENDED) (if (s.control.business(biz)?.suspendedReason == Suspension.PAY) "Este negocio está suspendido por falta de pago: paga en Mi plan para reactivarlo." else "Este negocio está suspendido. Comunícate con Vitrina POS.") else "El plan venció: puedes consultar y respaldar, pero no registrar. Renueva para seguir vendiendo.")
                var user = s.user(call, ctx, repo)
                // Los que entran con PIN (un empleado sin entrada al programa no cuenta para el plan ni pide PIN).
                val active = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
                // Ventas hechas sin conexión: son de quien vendió (aunque ahora esté otro conectado o ya no esté activo).
                // En el celular personal de un empleado, solo las suyas.
                (r.op as? Op.RecordSale)?.takeIf { it.offline && it.userId != null }?.let { sale ->
                    val seller = repo.db.appUserQueries.selectAll().executeAsList().firstOrNull { it.id == sale.userId }
                    // Seguridad (fase 2): solo si esa persona entró con su PIN en este equipo hace poco; si no, la venta se
                    // revisa con quien esté conectado ahora (sin nadie, espera en la cola a que alguien entre).
                    if (seller != null && (ctx.device.memberUserId == null || ctx.device.memberUserId == seller.id) &&
                        com.vitrinapos.data.SellerCheck.trusted(repo, ctx.device.id, seller.id)) user = seller
                }
                // Modo ponchador (60): la marca no lleva a nadie que haya entrado; vale solo desde un equipo encendido como
                // ponchador (nunca desde el celular personal de un empleado).
                val kiosk = r.op is Op.KioskPunch
                if (kiosk && (ctx.device.memberUserId != null || !com.vitrinapos.data.Ponchador.isStation(repo.currentSettings(), ctx.device.id)))
                    throw ApiError(HttpStatusCode.Forbidden, "Este equipo no está encendido como ponchador")
                if (user == null && active.isNotEmpty() && !kiosk) throw ApiError(HttpStatusCode.Unauthorized, NEED_PIN)
                Rules.moduleFor(r.op)?.let { m -> if (m !in ent.modules) throw ApiError(HttpStatusCode.Forbidden, "Tu plan no incluye el módulo de ${Billing.MODULE_NAMES[m] ?: m}") }
                // La regla única de qué ve cada tipo: lo de un módulo que su tipo de negocio no ve (sin extra ni datos) no entra.
                Rules.moduleFor(r.op)?.let { m -> TiposDeNegocio.foreignModule(repo, ent, m)?.let { f -> throw ApiError(HttpStatusCode.Forbidden, "${f.title} no es de tu tipo de negocio") } }
                // Encender en Configuración un módulo que el plan no trae, o que su tipo no ve, no tiene efecto (esa parte del pedido se ignora).
                val op = r.op.let { o ->
                    if (o !is Op.SaveSettings) o
                    else TiposDeNegocio.dropForeignModules(repo, ent, o.copy(values = o.values.filterNot { (k, v) -> v == "true" && SETTING_MODULE[k]?.let { m -> m !in ent.modules } == true }))
                }
                if (op is Op.SaveUser && op.id == null && op.active && ent.maxUsers > 0 && active.size >= ent.maxUsers)
                    throw ApiError(HttpStatusCode.Forbidden, "Tu plan permite ${ent.maxUsers} usuarios activos")
                // Reactivar a un usuario que entra al programa cuenta como uno más del plan.
                if (op is Op.SetUserActive && op.active && ent.maxUsers > 0 && active.none { it.id == op.id } && active.size >= ent.maxUsers &&
                    repo.db.appUserQueries.selectById(op.id).executeAsOneOrNull()?.usesApp == 1L)
                    throw ApiError(HttpStatusCode.Forbidden, "Tu plan permite ${ent.maxUsers} usuarios activos: desactiva otro o cambia de plan para reactivarlo")
                // Recursos Humanos: dar entrada al programa a un empleado cuenta como un usuario más del plan.
                if (op is Op.SaveEmployee && op.e.usesApp && op.e.active && ent.maxUsers > 0 && active.none { it.id == op.e.id } && active.size >= ent.maxUsers)
                    throw ApiError(HttpStatusCode.Forbidden, "Tu plan permite ${ent.maxUsers} usuarios que entran al programa. Puedes registrarlo sin entrada al programa.")
                Rules.deny(op, user)?.let { throw ApiError(HttpStatusCode.Forbidden, it) }
                // Masajes (96): con "Solo mi agenda", solo sus citas.
                com.vitrinapos.data.SpaMine.denyOwn(repo, op, user)?.let { throw ApiError(HttpStatusCode.Forbidden, it) }
                // Sucursales que permite el plan.
                // Los almacenes (solo guardan, no venden) no cuentan para el límite de sucursales del plan.
                if (op is Op.SaveBranch && op.id == null && op.warehouse != true && ent.maxBranches > 0 &&
                    repo.db.branchQueries.selectAll().executeAsList().count { it.active == 1L && it.warehouse == 0L } >= ent.maxBranches)
                    throw ApiError(HttpStatusCode.Forbidden, "Tu plan permite ${ent.maxBranches} ${if (ent.maxBranches == 1) "sucursal" else "sucursales"}. Cambia de plan para agregar otra.")
                // El RNC de la facturación electrónica recibe facturas en la nube: no puede tenerlo otro negocio.
                val newRnc = (op as? Op.SaveSettings)?.values?.get("fiscalRnc")?.filter(Char::isDigit)
                if (!newRnc.isNullOrBlank()) s.control.receptorBusiness(newRnc)?.let { other ->
                    if (other != biz) throw ApiError(HttpStatusCode.Conflict, "Ese RNC ya está registrado en otro negocio de Vitrina POS. Escríbenos si es tuyo.")
                }
                // El enlace de las reservas en línea es único entre todos los negocios.
                val newSlug = (op as? Op.SaveSettings)?.values?.get("bookingSlug")
                if (!newSlug.isNullOrBlank()) {
                    val clean = com.vitrinapos.data.Bookings.slug(newSlug)
                    if (clean != newSlug || clean.length < 3 || clean in com.vitrinapos.data.Bookings.reservedSlugs)
                        throw ApiError(HttpStatusCode.UnprocessableEntity, "El enlace debe tener de 3 a 40 letras o números, sin espacios ni acentos (puedes usar guiones)")
                    s.control.bookingBusiness(clean)?.let { other ->
                        if (other != biz) throw ApiError(HttpStatusCode.Conflict, "Ese enlace ya lo usa otro negocio. Prueba con otro.")
                    }
                }
                // Reservas separadas por módulo: el enlace de la página del lavadero y el de masajes (cada uno único).
                val slugsTouched = (op as? Op.SaveSettings)?.values?.keys?.any { it in Reservas.SLUG_KEYS } == true
                if (op is Op.SaveSettings && slugsTouched) reservas.checkSlugs(biz, repo, op.values)
                // Vitrina Pedidos (fase 3): al vincular una cuenta, la nube pone su nombre, teléfono y correo (solo de quien ha pedido aquí).
                val op2 = (op as? Op.LinkShopCustomer)?.let { s.tienda.pagos.enrichLink(repo, it) } ?: op
                // Catálogo en línea: la portada de antes (si se cambia o se quita, se borra del servidor).
                val oldCover = if ((op as? Op.SaveSettings)?.values?.containsKey(com.vitrinapos.data.OnlineCatalog.SETTING) == true)
                    com.vitrinapos.data.OnlineCatalog.config(repo.currentSettings()).cover else ""
                // Taller: el estado de antes (para "Equipo listo" por WhatsApp automático solo al pasar a lista).
                val prevRepairStatus = (op as? Op.SetRepairStatus)?.let { repo.db.repairQueries.selectById(it.id).executeAsOneOrNull()?.status }
                // Vitrina Pedidos: cómo estaban los pedidos de la app que toca (para "Avísame en este celular").
                val shopBefore = s.tienda.avisos.before(repo, op)
                // La operación es de la sucursal del equipo que la hizo (la decide el dueño, no el equipo).
                val (result, repeated) = repo.applyLocalOnce(Rules.stamp(op2, user, ctx.device.id), user?.name ?: "Dueño", ctx.device.name, ctx.device.branchId, opId = r.opId)
                // Vitrina Pedidos (fase 3): el directorio se pone al día con lo que guarda el negocio.
                if (!repeated) s.tienda.directorio.touch(biz, repo, op)
                // Tasa del dólar: el negocio encendió o apagó "Sola cada día" o cambió su margen (su tasa se pone ya).
                if (!repeated && op is Op.SaveSettings && com.vitrinapos.data.TasaDolar.AUTO_KEY in op.values)
                    runCatching { s.tasa.businessChanged(biz, repo) }.onFailure { log.warn("Tasa del dólar: no se puso la del negocio {}", biz, it) }
                if (newRnc != null) { if (newRnc.isBlank()) s.control.clearReceptor(biz) else s.control.setReceptor(newRnc, biz) }
                if (slugsTouched) reservas.syncSlugs(biz, repo)
                if (oldCover.isNotBlank() && !repeated) s.catalogo.coverChanged(biz, repo, oldCover)
                if (Modules.FISCAL in ent.modules) s.fiscalPoke(biz)
                if (op is Op.CreateOrder) s.orderExpiry.touch(biz, repo)
                // Catálogo Vitrina: un producto nuevo hecho a mano con código de barras (si el negocio comparte). Nunca detiene la operación.
                if (op is Op.SaveProduct && op.draft.id == null && !repeated) (result as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()?.let { id ->
                    runCatching { s.catalog.fromNewProduct(biz, repo, id) }.onFailure { log.warn("Catálogo Vitrina: no se anotó el producto {}", id, it) }
                }
                // Recursos Humanos: al pagar la nómina, cada empleado con correo recibe su volante (sin que haya que hacer nada más).
                if (op is Op.PayPayroll && !repeated) runCatching { s.sendPayslips(biz, repo, op) }
                // Fiados de equipos: el recibo por correo al cliente (si está encendido y tiene correo) y por WhatsApp automático.
                // Sale en la fila de fondo: el equipo no espera a Meta ni a Resend (incidente del 11/12).
                val who = user?.name ?: "Dueño"
                if (op is Op.CollectFiado && !repeated) (result as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()?.let { id ->
                    s.background.run("recibo-fiado") { s.tenants.use(biz) { r -> runCatching { s.fiados.receipt(biz, r, id, who) }.onFailure { log.warn("Fiados: no se envió el recibo {}", id, it) } } }
                }
                // Mejoras (90): al aprobar el comprobante de transferencia que subió el cliente, también su recibo.
                if (op is Op.DecideFiadoProof && op.approve && !repeated) repo.db.fiadoQueries.proofById(op.proofId).executeAsOneOrNull()?.payId?.let { id ->
                    s.background.run("recibo-fiado") { s.tenants.use(biz) { r -> runCatching { s.fiados.receipt(biz, r, id, who) }.onFailure { log.warn("Fiados: no se envió el recibo {}", id, it) } } }
                }
                // Taller: al quedar lista la orden, "Equipo listo" por WhatsApp automático (si el cliente aceptó), también de fondo.
                if (op is Op.SetRepairStatus && !repeated && prevRepairStatus != null && s.whatsapp.becameReady(repo, prevRepairStatus, op.status))
                    s.background.run("equipo-listo") { s.tenants.use(biz) { r -> runCatching { s.whatsapp.repairReady(biz, r, op.id, who) }.onFailure { log.warn("WhatsApp: no salió el aviso de la orden {}", op.id, it) } } }
                // Masajes: "Cita agendada" por WhatsApp automático (si está encendido), de fondo, al agendar desde un equipo.
                val newAppt = if (repeated) null else when {
                    op is Op.SaveAppointment && op.id == null -> (result as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()
                    op is Op.CreateBooking && op.kind == com.vitrinapos.data.BookingKind.SPA ->
                        (result as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()?.let { repo.db.bookingQueries.byId(it).executeAsOneOrNull()?.appointmentId }
                    else -> null
                }
                if (newAppt != null) s.background.run("cita-agendada") { s.tenants.use(biz) { r -> runCatching { s.citas.booked(biz, r, newAppt, who) }.onFailure { log.warn("WhatsApp: no salió \"Cita agendada\" {}", newAppt, it) } } }
                // Vitrina Pedidos: el aviso al celular del cliente si su pedido cambió (se manda en otro hilo; nunca detiene la operación).
                if (!repeated) s.tienda.avisos.after(biz, repo, shopBefore)
                // Un usuario eliminado ya no tiene acceso con su correo ni sus celulares.
                if (op is Op.DeleteUser && !repeated) runCatching { s.control.revokeMember(biz, op.id) }
                call.respond(ApiResponse(result = result, last = repo.maxSeq(), orphanEncf = if (repeated) repo.voidOrphan(op) else ""))
            }
            get("/cambios") {
                val ctx = s.device(call)
                val repo = s.tenants.repo(ctx.claims.business)
                val since = call.request.queryParameters["desde"]?.toLongOrNull() ?: 0
                // Pedidos que pasaron su hora: se vencen antes de mandar los cambios (la caja lo ve al momento).
                s.orderExpiry.touch(ctx.claims.business, repo)
                // El número del plan que tiene el equipo (&plan=N): si el plan cambió desde entonces, se responde sin esperar.
                val plan = s.control.planRevision(ctx.claims.business)
                val rev = plan.value
                val known = call.request.queryParameters["plan"]?.toLongOrNull()
                // &tablas=a,b: un equipo que se actualizó pide de nuevo, desde el inicio y por páginas, las filas de ahora de
                // solo las tablas que su versión anterior no guardaba (o guardaba sin sus columnas nuevas). Nunca espera.
                val tables = call.request.queryParameters["tablas"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
                if (tables == null && call.request.queryParameters["esperar"] == "1" && repo.maxSeq() <= since && !s.stopping.value && (known == null || known == rev)) {
                    // Espera sin ocupar ningún hilo (se suspende) hasta un cambio, un cambio del plan (un pago aprobado), 25 s
                    // o que el servidor se apague.
                    withTimeoutOrNull(25_000) {
                        kotlinx.coroutines.flow.combine(repo.changeSignal, s.stopping, plan) { seq, stop, r -> seq > since || stop || r != rev }.first { it }
                    }
                }
                val limit = 400L
                // Primera descarga de un equipo: sin el historial viejo (2.7f). Lo pide después, al abrirlo.
                val page = repo.changesPage(since, limit, recent = call.request.queryParameters["reciente"] == "1", tables = tables)
                // El celular propio de un empleado no recibe los datos de Recursos Humanos de los demás.
                // Las cuentas personales del dueño (deudas personales) solo le llegan si tiene ese permiso.
                val member = ctx.device.memberUserId
                // Un equipo compartido (la caja, la computadora de la tienda): salarios, cédulas y la nómina solo si quien entró
                // en él con su PIN puede verlos (HrPrivacy). Sin sesión (o vencida), como quien no tiene el permiso.
                val privacy = if (member != null) null else com.vitrinapos.data.HrPrivacy.level(
                    runCatching { s.user(call, ctx, repo) }.getOrNull(), repo.db.appUserQueries.selectAll().executeAsList())
                val shared = privacy?.let { com.vitrinapos.data.HrPrivacy.filter(page.changes, it) }
                val changes = member?.let { m ->
                    val u = repo.db.appUserQueries.selectById(m).executeAsOneOrNull()
                    MemberPrivacy.filter(page.changes, m, personal = u != null && Rules.can(u, com.vitrinapos.data.Permission.PERSONAL_DEBTS))
                        // Masajes (96): la terapeuta con "Solo mi agenda" no recibe la caja, las ventas ni las cuentas en su celular.
                        .let { if (com.vitrinapos.data.SpaMine.only(u)) com.vitrinapos.data.SpaMine.filter(it, com.vitrinapos.data.SpaMine.therapistOf(repo.currentSettings(), u!!)) else it }
                } ?: shared?.changes ?: page.changes
                // El plan como está ahora (sale de lo guardado en memoria: no cuesta nada): el equipo lo ve al momento. El número
                // se lee antes que el plan: si cambia entre los dos, la próxima espera responde enseguida.
                val planRev = plan.value
                val ent = runCatching { s.entitlements(ctx.claims.business) }.getOrNull()
                call.respond(ApiResponse(epoch = s.epoch(repo), last = page.last, more = page.more, changes = changes, result = JsonNull, required = s.minVersionInfo(),
                    entitlements = ent, planRev = planRev, privacy = privacy, redacted = shared?.altered == true))
            }
            post("/errores") {
                // Errores con los que se cerró la app en este equipo (2.7g · D3); los manda al volver a abrirla.
                val ctx = s.device(call)
                val list = call.receive<List<AppErrorReport>>()
                call.respond(Message(message = "${s.recordErrors(ctx.claims.business, ctx.device.id, list)} errores anotados"))
            }
            get("/historial") {
                // Ventas viejas que el equipo ya no guarda (2.7f): una (id o número) o las anteriores a una fecha.
                val ctx = s.device(call)
                val p = call.request.queryParameters
                val q = HistoryQuery(p["antes"]?.toLongOrNull(), p["limite"]?.toIntOrNull() ?: 200, p["venta"]?.toLongOrNull(), p["numero"]?.toLongOrNull(), p["cliente"]?.toLongOrNull())
                val changes = s.tenants.use(ctx.claims.business) { it.historyRows(q) }
                call.respond(ApiResponse(changes = changes, result = JsonNull))
            }

            // ---------- Fotos ----------
            get("/fotos/{nombre}") {
                val ctx = s.device(call)
                val name = call.parameters["nombre"].orEmpty()
                if (!IMAGE_NAME.matches(name)) throw ApiError(HttpStatusCode.BadRequest, "Nombre no válido")
                // Los documentos de los empleados (cédula, contrato, licencias) no se dan al celular personal de un empleado.
                if (name.startsWith("hd_") && ctx.device.memberUserId != null) throw ApiError(HttpStatusCode.Forbidden, "Ese documento no se ve desde este equipo")
                // Las fotos del ponchador tampoco (solo las ve Recursos Humanos, desde los equipos del negocio).
                if (com.vitrinapos.data.Ponchador.isPhoto(name) && ctx.device.memberUserId != null) throw ApiError(HttpStatusCode.Forbidden, "Esa foto no se ve desde este equipo")
                val f = File(s.tenants.repo(ctx.claims.business).imagesDir, name)
                if (!f.exists()) throw ApiError(HttpStatusCode.NotFound, "No existe la foto")
                call.respondStored(f)
            }
            put("/fotos/{nombre}") {
                val ctx = s.device(call)
                val name = call.parameters["nombre"].orEmpty()
                if (!IMAGE_NAME.matches(name)) throw ApiError(HttpStatusCode.BadRequest, "Nombre no válido")
                val size = call.request.header("Content-Length")?.toLongOrNull() ?: throw ApiError(HttpStatusCode.LengthRequired, "Falta el tamaño de la foto")
                if (size > 8L * 1024 * 1024) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 8 MB)")
                val bytes = call.receiveChannel().toInputStream().use { it.readLimited(8 * 1024 * 1024 + 1) }
                if (bytes.size > 8 * 1024 * 1024) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 8 MB)")
                // Solo fotos y PDF de verdad (se mira el contenido): una página o un script disfrazado de foto se rechaza.
                Archivos.check(name, bytes)
                s.savePhoto(ctx.claims.business, s.tenants.repo(ctx.claims.business).imagesDir, name, bytes)
                call.respond(Message(message = "Foto guardada"))
            }

            // ---------- Pasar los datos de un equipo a la nube ----------
            post("/migrar") {
                // Solo el dueño con su correo, y solo sobre un negocio recién creado (no pisa datos de la nube).
                val c = call.bearer()?.let { Secure.verify(s.config.tokenSecret, it) }?.takeIf { s.ownerValid(it) }
                    ?: throw ApiError(HttpStatusCode.Unauthorized, "Entra con tu correo y contraseña")
                if (!s.tenants.isFresh(c.business)) throw ApiError(HttpStatusCode.Conflict, "Este negocio ya tiene datos en la nube: no se pueden reemplazar")
                val size = call.request.header("Content-Length")?.toLongOrNull() ?: throw ApiError(HttpStatusCode.LengthRequired, "Falta el tamaño del archivo")
                if (size > 512L * 1024 * 1024) throw ApiError(HttpStatusCode.PayloadTooLarge, "La base es demasiado grande (máximo 512 MB)")
                // Se escribe a disco por partes (no se carga en memoria: puede pesar cientos de MB).
                val upload = File(s.tenants.dir(c.business).apply { mkdirs() }, "subida.db")
                try {
                    upload.outputStream().use { out -> call.receiveChannel().toInputStream().use { it.copyLimited(out, 512L * 1024 * 1024 + 1) } }
                    if (upload.length() > 512L * 1024 * 1024) throw ApiError(HttpStatusCode.PayloadTooLarge, "La base es demasiado grande (máximo 512 MB)")
                    s.tenants.replaceWith(c.business, upload)
                } finally { if (upload.exists()) upload.delete() }
                s.tenants.repo(c.business).applyLocal(Op.LogEvent("Pasó los datos de un equipo a la nube", ""), "Dueño", "Nube")
                s.syncReceptor(c.business)
                call.respond(Message(message = "Datos subidos"))
            }

            // ---------- Cobros en línea: claves de Azul y CardNET (se guardan cifradas y no vuelven) ----------
            post("/cobros/cuenta") {
                val (biz, who) = s.settingsManager(call)
                val r = call.receive<PayAccountReq>()
                s.pay.save(s.tenants.repo(biz), r.provider, r.env, r.fields, who)
                call.respond(Message(message = "${Payments.providerName(r.provider)} conectado"))
            }
            post("/cobros/cuenta/quitar") {
                val (biz, who) = s.settingsManager(call)
                val r = call.receive<PayProviderReq>()
                s.pay.remove(s.tenants.repo(biz), r.provider, who)
                call.respond(Message(message = "${Payments.providerName(r.provider)} desconectado"))
            }
            // Enlace de pago: lo crea la nube (da el código) y devuelve la dirección para mandarla por WhatsApp.
            post("/cobros/enlace") {
                val ctx = s.device(call)
                val biz = ctx.claims.business
                val repo = s.tenants.repo(biz)
                val u = s.user(call, ctx, repo)
                val r = call.receive<PayLinkReq>()
                val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
                val need = if (r.target == Payments.TO_RECEIVABLE) Permission.COLLECT else Permission.SELL
                if (users.isNotEmpty() && (u == null || !Rules.can(u, need))) throw ApiError(HttpStatusCode.Forbidden, "No tienes permiso para cobrar con enlace")
                val st = repo.currentSettings()
                val provider = Payments.linkProvider(st) ?: Payments.PAYPAL.takeIf { Payments.linkPaypal(st) }
                    ?: throw ApiError(HttpStatusCode.Conflict, "Enciende los enlaces de pago en Más → Cobros en línea")
                val code = reservas.newLinkCode(biz)
                repo.applyLocal(Op.CreatePayLink(code, r.target, r.clientId, r.quoteId, r.clientName, r.phone, r.concept, r.detail, r.amount, r.days, provider,
                    u?.name ?: "Dueño"), u?.name ?: "Dueño", ctx.device.name, ctx.device.branchId)
                call.respond(PayLinkMade(code, reservas.baseUrl(call.request.host()) + "/p/" + code))
            }
            // Membresías que se cobran solas: el enlace para que el cliente guarde su tarjeta, y quitar la tarjeta guardada.
            post("/cobros/membresia/enlace") {
                val ctx = s.device(call)
                val biz = ctx.claims.business
                val repo = s.tenants.repo(biz)
                val u = s.memberAutoUser(call, ctx, repo, biz)
                val r = call.receive<AutoPayLinkReq>()
                if (r.kind !in setOf(Payments.AUTO_WASH, Payments.AUTO_SPA)) throw ApiError(HttpStatusCode.BadRequest, "Membresía no válida")
                call.respond(s.memberAuto.createLink(biz, repo, r.kind, r.memberId, u?.name ?: "Dueño", ctx.device.name, ctx.device.branchId, call.request.host()))
            }
            post("/cobros/membresia/quitar") {
                val ctx = s.device(call)
                val biz = ctx.claims.business
                val repo = s.tenants.repo(biz)
                val u = s.memberAutoUser(call, ctx, repo, biz)
                s.memberAuto.remove(repo, call.receive<AutoPayIdReq>().id, u?.name ?: "Dueño", ctx.device.name, ctx.device.branchId)
                call.respond(Message(message = "Tarjeta quitada: ya no se cobra sola"))
            }
            // Tasa del dólar: la lectura más nueva (la app la muestra al elegir "Sola cada día").
            get("/cobros/tasa") {
                s.device(call)
                call.respond(s.tasa.latest())
            }
            post("/cobros/cuenta/probar") {
                val (biz, _) = s.settingsManager(call)
                val r = call.receive<PayProviderReq>()
                call.respond(Message(message = s.pay.test(s.tenants.repo(biz), r.provider)))
            }

            // ---------- Facturación electrónica en la nube (2.4) ----------
            post("/fiscal/certificado") {
                val (biz, who) = s.fiscalManager(call)
                val r = call.receive<CertUpload>()
                val bytes = runCatching { java.util.Base64.getDecoder().decode(r.p12) }.getOrNull()
                    ?: throw ApiError(HttpStatusCode.BadRequest, "El archivo del certificado no es válido")
                if (bytes.isEmpty() || bytes.size > 64 * 1024) throw ApiError(HttpStatusCode.BadRequest, "El archivo no parece un certificado .p12")
                val repo = s.tenants.repo(biz)
                val cert = repo.fiscal.installCertificate(bytes, r.password.toCharArray())
                // Certificado nuevo: las copias de los equipos se renuevan solas (la lista empieza vacía).
                repo.applyLocal(Op.SaveSettings(mapOf("fiscalCloudCert" to CloudCert.of(cert, who, System.currentTimeMillis()).format(), "fiscalCertCopies" to "")), who, "Nube")
                s.fiscalPoke(biz)
                call.respond(Message(message = "Certificado de ${cert.holder} guardado en la nube"))
            }
            post("/fiscal/certificado/quitar") {
                val (biz, who) = s.fiscalManager(call)
                val repo = s.tenants.repo(biz)
                repo.fiscal.removeCertificate()
                repo.applyLocal(Op.SaveSettings(mapOf("fiscalCloudCert" to "", "fiscalCertCopies" to "")), who, "Nube")
                call.respond(Message(message = "Certificado quitado de la nube"))
            }
            get("/fiscal/certificado/copia") {
                // Copia para firmar sin internet: solo si el administrador lo permite. Queda anotado qué equipo la tiene.
                val ctx = s.device(call)
                val biz = ctx.claims.business
                s.requireFiscalModule(biz)
                val repo = s.tenants.repo(biz)
                if (!repo.currentSettings().fiscalCertOnClients) throw ApiError(HttpStatusCode.Forbidden, "El administrador no permite firmar sin internet en los equipos")
                // La firma legal del negocio: nunca a un celular personal de empleado, y solo con el PIN de quien maneja la facturación.
                if (ctx.device.memberUserId != null) throw ApiError(HttpStatusCode.Forbidden, "Un celular personal no guarda la firma del negocio")
                val users = com.vitrinapos.data.Hr.loginUsers(repo.db.appUserQueries.selectAll().executeAsList())
                val who = s.user(call, ctx, repo)
                if (users.isNotEmpty() && (who == null || !Rules.can(who, Permission.FISCAL)))
                    throw ApiError(HttpStatusCode.Forbidden, "Para copiar el certificado a este equipo entra con el PIN de quien maneja la facturación electrónica")
                val raw = repo.fiscal.certificateForDevices() ?: throw ApiError(HttpStatusCode.NotFound, "La nube no tiene certificado digital")
                val copies = repo.fiscal.certCopies.filter { it.deviceId != ctx.device.id } + CertCopy(ctx.device.id, ctx.device.name, System.currentTimeMillis())
                repo.applyLocal(Op.SaveSettings(mapOf("fiscalCertCopies" to CertCopy.format(copies))), who?.name ?: "Nube", ctx.device.name, ctx.device.branchId)
                repo.applyLocal(Op.LogEvent("Copió el certificado digital", "Al equipo ${ctx.device.name}"), who?.name ?: "Dueño", ctx.device.name, ctx.device.branchId)
                call.respond(CertCopyData(java.util.Base64.getEncoder().encodeToString(raw)))
            }
            post("/fiscal/probar") {
                val (biz, _) = s.fiscalManager(call)
                val repo = s.tenants.repo(biz)
                val msg = try {
                    // Con el límite y el corte de la DGII: si no contesta, se dice enseguida (no se esperan los 45 s de cada vez).
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { s.dgiiGuard.call { repo.fiscal.testConnection() } }
                } catch (e: java.io.IOException) {
                    throw ApiError(HttpStatusCode.BadGateway, "La DGII respondió: ${e.message}")
                }
                call.respond(Message(message = msg))
            }
            post("/fiscal/revision") {
                // Revisión previa del asistente de certificación: ensayo de cada tipo validado con los esquemas de la DGII.
                val (biz, _) = s.fiscalManager(call)
                val repo = s.tenants.repo(biz)
                val st = repo.settings.value
                val checks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.vitrinapos.data.CertWizard.reviewLocal(st, repo.fiscal.emitter(st), System.currentTimeMillis(), DgiiSchemas::validate)
                }
                call.respond(checks)
            }
            post("/fiscal/pruebas/archivo") {
                // Excel del portal de certificación: se revisa cada caso con los esquemas antes de enviar nada.
                val (biz, _) = s.fiscalManager(call)
                val r = call.receive<CertTestUpload>()
                val bytes = runCatching { java.util.Base64.getDecoder().decode(r.data) }.getOrNull()
                    ?: throw ApiError(HttpStatusCode.BadRequest, "El archivo no es válido")
                if (bytes.isEmpty() || bytes.size > 15 * 1024 * 1024) throw ApiError(HttpStatusCode.BadRequest, "El archivo no parece el Excel de la DGII")
                val set = try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { s.certTests.load(biz, r.name.take(120), bytes) }
                } catch (e: IllegalArgumentException) { throw ApiError(HttpStatusCode.BadRequest, e.message ?: "No se pudo leer el archivo") }
                catch (e: IllegalStateException) { throw ApiError(HttpStatusCode.Conflict, e.message ?: "No se pudo cargar") }
                call.respond(CertTestReply(set.light()))
            }
            get("/fiscal/pruebas/{tipo}") {
                val (biz, _) = s.fiscalManager(call)
                val kind = call.parameters["tipo"].orEmpty()
                call.respond(CertTestReply(s.certTests.state(biz, kind)?.light()))
            }
            post("/fiscal/pruebas/{tipo}/enviar") {
                val (biz, _) = s.fiscalManager(call)
                val kind = call.parameters["tipo"].orEmpty()
                val mode = call.receive<CertTestSend>().mode.takeIf { it in setOf("pendientes", "todo", "consultar") } ?: "pendientes"
                val set = try { s.certTests.start(biz, kind, mode) }
                catch (e: IllegalArgumentException) { throw ApiError(HttpStatusCode.BadRequest, e.message ?: "No se pudo enviar") }
                catch (e: IllegalStateException) { throw ApiError(HttpStatusCode.Conflict, e.message ?: "No se pudo enviar") }
                call.respond(CertTestReply(set.light()))
            }
            get("/fiscal/pruebas-e32") {
                // Los E32 menores de RD$250 mil firmados: se suben en el portal de certificación.
                val (biz, _) = s.fiscalManager(call)
                val zip = s.certTests.signedE32Zip(biz) ?: throw ApiError(HttpStatusCode.NotFound, "Todavía no hay facturas de consumo firmadas")
                call.respond(CertCopyData(java.util.Base64.getEncoder().encodeToString(zip)))
            }
            post("/fiscal/reentregar/{id}") {
                // Vuelve a intentar la entrega de una e-CF al receptor electrónico del cliente (2.4c).
                val (biz, _) = s.fiscalManager(call)
                val id = call.parameters["id"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Comprobante no válido")
                s.tenants.repo(biz).fiscal.retryDelivery(id); s.fiscalPoke(biz)
                call.respond(Message(message = "Se vuelve a entregar"))
            }
            post("/fiscal/reintentar/{id}") {
                val (biz, _) = s.fiscalManager(call)
                val id = call.parameters["id"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Comprobante no válido")
                s.tenants.repo(biz).fiscal.retry(id); s.fiscalPoke(biz)
                call.respond(Message(message = "Se vuelve a enviar"))
            }

            // ---------- Pagar el plan (2.8) ----------
            get("/cobro") { call.respond(s.billing.view(s.manager(call))) }
            // La foto del comprobante que mandó el propio negocio (para verla en la app).
            get("/cobro/{id}/comprobante") {
                val biz = s.manager(call)
                val id = call.parameters["id"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Pago no válido")
                if (s.control.payment(id)?.businessId != biz) throw ApiError(HttpStatusCode.NotFound, "No hay comprobante")
                val f = s.billing.receiptFile(id) ?: throw ApiError(HttpStatusCode.NotFound, "No hay comprobante")
                call.respondStored(f)
            }
            post("/cobro/transferencia") {
                val biz = s.manager(call)
                if (call.request.header("Content-Length")?.toLongOrNull()?.let { it > 12L * 1024 * 1024 } == true) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 8 MB)")
                val r = call.receive<TransferRequest>()
                val bytes = runCatching { java.util.Base64.getDecoder().decode(r.image) }.getOrElse { throw ApiError(HttpStatusCode.BadRequest, "No se pudo leer la foto") }
                call.respond(s.billing.transfer(biz, r.months, r.reference, bytes))
            }
            // Pagar el plan en línea (tarjeta o PayPal): devuelve la página que lleva al banco.
            post("/cobro/en-linea") {
                val biz = s.manager(call)
                val r = call.receive<PlanPayRequest>()
                call.respond(s.billing.startOnline(biz, r.months, r.method, call.siteOrigin()))
            }
            // Renovación automática (Cobros 2): solo el dueño o un administrador.
            post("/cobro/auto") {
                val biz = s.manager(call)
                s.autoRenew.switch(biz, call.receive<AutoRenewSwitch>().on)
                call.respond(s.billing.view(biz))
            }
            post("/cobro/tarjeta/quitar") {
                val biz = s.manager(call)
                s.autoRenew.remove(biz)
                call.respond(s.billing.view(biz))
            }
            post("/cobro/tarjeta") {
                val biz = s.manager(call)
                call.respond(s.billing.startCardChange(biz, call.siteOrigin()))
            }
            // Cambiar de plan (planes, cotizar, cambiar y cancelar la bajada programada): solo el dueño o un administrador.
            cambioPlanApi(s) { s.manager(it) }

            // ---------- Equipos ----------
            get("/equipos") { call.respond(s.control.devices(s.manager(call))) }
            post("/equipos/{id}/quitar") {
                val biz = s.manager(call)
                val id = call.parameters["id"].orEmpty()
                if (!s.removeDevice(biz, id, "Quitó el acceso a un equipo", id)) throw ApiError(HttpStatusCode.NotFound, "Ese equipo no existe")
                call.respond(Message(message = "El equipo ya no tiene acceso"))
            }
            // ---------- Empleados con su propio correo ----------
            get("/miembros") { call.respond(s.control.members(s.manager(call))) }
            post("/miembros/invitar") {
                val biz = s.manager(call)
                val r = call.receive<InviteRequest>()
                val email = r.email.trim().lowercase()
                if (!VitrinaServer.isEmail(email)) throw ApiError(HttpStatusCode.BadRequest, "Escribe un correo válido")
                if (!mailLimit.allow("correo:" + email)) throw ApiError(HttpStatusCode.TooManyRequests, "Ya se envió una invitación a ese correo. Espera un minuto.")
                val repo = s.tenants.repo(biz)
                val user = repo.db.appUserQueries.selectById(r.userId).executeAsOneOrNull()?.takeIf { it.active == 1L }
                    ?: throw ApiError(HttpStatusCode.NotFound, "Ese usuario no existe o está desactivado")
                if (user.usesApp == 0L) throw ApiError(HttpStatusCode.BadRequest, "${user.name} no tiene entrada al programa: enciéndela en su ficha (Recursos Humanos)")
                val owner = s.control.business(biz)!!.accountId
                if (s.control.accountByEmail(email)?.first?.id == owner) throw ApiError(HttpStatusCode.BadRequest, "Ese es el correo del dueño de la cuenta")
                if (s.control.members(biz).any { it.email == email && it.userId != user.id && it.status == "ACTIVO" })
                    throw ApiError(HttpStatusCode.Conflict, "Ese correo ya tiene acceso con otro usuario de este negocio")
                val id = s.control.invite(biz, user.id, email)
                val code = Secure.digits(6)
                s.control.setInviteCode(id, Secure.sha256("$id:$code"))
                val name = s.control.business(biz)!!.name
                s.mail.send(email, "Te invitaron a $name en Vitrina POS: código $code",
                    "Hola ${user.name}:\n\n$name te dio acceso a Vitrina POS con este correo.\n\n" +
                        "1. Instala Vitrina POS en tu celular o computadora.\n" +
                        "2. En \"Iniciar sesión\" toca \"¿Te invitaron? Activa tu acceso\".\n" +
                        "3. Escribe este correo, el código $code y tu contraseña.\n\n" +
                        "El código vence en 7 días. En la caja del negocio sigues entrando con tu PIN.\n\nSi no esperabas este correo, ignóralo.")
                repo.applyLocal(Op.LogEvent("Invitó a un usuario por correo", "${user.name} · $email"), "Dueño", "Nube")
                call.respond(Message(message = "Invitación enviada a $email"))
            }
            post("/miembros/{userId}/quitar") {
                val biz = s.manager(call)
                val userId = call.parameters["userId"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Falta el usuario")
                if (s.control.revokeMember(biz, userId) == 0) throw ApiError(HttpStatusCode.NotFound, "Ese usuario no tiene acceso con correo")
                val name = s.tenants.repo(biz).db.appUserQueries.selectById(userId).executeAsOneOrNull()?.name.orEmpty()
                s.tenants.repo(biz).applyLocal(Op.LogEvent("Quitó el acceso con correo", name), "Dueño", "Nube")
                call.respond(Message(message = "Acceso quitado"))
            }
            post("/equipos/{id}/sucursal") {
                // El dueño (o un administrador) cambia la sucursal de un equipo.
                val biz = s.manager(call)
                val b = call.receive<DeviceBranchRequest>().branchId
                if (s.branchesOf(biz).none { it.id == b }) throw ApiError(HttpStatusCode.BadRequest, "Esa sucursal no existe o está desactivada")
                if (s.control.setDeviceBranch(biz, call.parameters["id"].orEmpty(), b) == 0) throw ApiError(HttpStatusCode.NotFound, "Ese equipo no existe")
                call.respond(Message(message = "Sucursal cambiada"))
            }
            post("/equipos/{id}/nombre") {
                val biz = s.manager(call)
                s.control.renameDevice(biz, call.parameters["id"].orEmpty(), call.receive<RenameRequest>().name)
                call.respond(Message(message = "Nombre cambiado"))
            }
        }

        // ================= Panel administrativo (dueño de Vitrina POS) =================
        route("/admin/v1") {
            // Lo que cambia algo queda en "Lo que se hizo en el panel"; entrar (clave + código) y la tarjeta de seguridad.
            install(panelAuditPlugin(s))
            panelSeguroRoutes(s) { s.requireAdmin(it) }
            get("/negocios") {
                s.requireAdmin(call)
                val monthAgo = System.currentTimeMillis() - 30 * 86_400_000L
                val contacts = s.control.businessContacts()
                val registered = s.control.businessCreatedAt()
                val suspendedSince = PanelActivity.suspendedSince(s.control.adminActivity(2000))
                val out = s.control.allBusinesses().map { b ->
                    val e = s.entitlements(b.id)
                    val sub = s.control.subscription(b.id)
                    val acc = s.control.account(b.accountId)
                    val devs = s.control.devices(b.id)
                    // Tamaño y uso del negocio (de su propia base).
                    var fiscal: AdminFiscal? = null
                    var rnc = ""; var phone = ""
                    val stats = if (s.tenants.exists(b.id)) runCatching {
                        val repo = s.tenants.repo(b.id)
                        val sales = repo.salesByBranch(monthAgo, Long.MAX_VALUE).values
                        fiscal = AdminFiscal.of(repo)
                        repo.settings.value.let { rnc = it.taxId.trim().ifBlank { com.vitrinapos.fiscal.TaxId.format(it.fiscalRnc.trim()) }; phone = it.phone.trim() }
                        listOf(
                            repo.db.branchQueries.selectAll().executeAsList().count { it.active == 1L }.toLong(),
                            repo.db.appUserQueries.selectAll().executeAsList().count { it.active == 1L }.toLong(),
                            sales.sumOf { it.second }, sales.sumOf { it.first },
                        )
                    }.getOrNull() else null
                    AdminBusiness(b.id, b.name, b.type, b.accountId, acc?.email ?: "", e.plan, e.state,
                        sub?.trialUntil, sub?.paidUntil, devs.count { !it.revoked }, s.control.extraModules(b.id), b.suspended,
                        ownerName = acc?.name.orEmpty(), branches = (stats?.get(0) ?: 1L).toInt(), users = (stats?.get(1) ?: 0L).toInt(),
                        sales30 = stats?.get(2) ?: 0L, sales30Count = (stats?.get(3) ?: 0L).toInt(),
                        lastUse = devs.mapNotNull { it.lastUse }.maxOrNull(), created = devs.minOfOrNull { it.created },
                        fiscalOn = fiscal?.on ?: false, fiscalEnv = fiscal?.env.orEmpty(), ecfPending = fiscal?.pending ?: 0,
                        ecfRejected = fiscal?.rejected ?: 0, ecfAccepted = fiscal?.accepted ?: 0,
                        certHolder = fiscal?.holder.orEmpty(), certUntil = fiscal?.until,
                        extraPrices = s.control.extraPrices(b.id), photosBytes = s.photosUsed(b.id),
                        whatsapp = contacts[b.id]?.first.orEmpty(), origin = contacts[b.id]?.second.orEmpty(),
                        registered = registered[b.id], rnc = rnc, phone = phone, suspendedSince = if (b.suspended) b.suspendedSince ?: suspendedSince[b.id] else null,
                        suspendedReason = if (b.suspended) Suspension.reason(b.suspendedReason) else "", planFor = s.control.equivalentPlans(e.plan),
                    )
                }
                call.respond(out)
            }
            post("/negocios/{id}/plan") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong(); val r = call.receive<PlanChange>()
                if (s.control.plan(r.plan) == null) throw ApiError(HttpStatusCode.BadRequest, "Ese plan no existe")
                val before = s.entitlements(id).modules
                s.control.setPlan(id, r.plan); s.control.adminLog("Cambió el plan", "negocio $id → ${r.plan}")
                // Pasar a un plan con Centro de masajes lo enciende en la app (los demás módulos los enciende el cliente si los quiere).
                if (Modules.SPA !in before && Modules.SPA in s.control.plan(r.plan)!!.modules) s.switchOnModule(id, Modules.SPA)
                call.respond(s.entitlements(id))
            }
            post("/negocios/{id}/pagado") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong(); val r = call.receive<PaidUntil>()
                if (r.months > 0) s.control.registerPayment(id, s.entitlements(id).plan, r.months, r.amount.coerceAtLeast(0), r.until)
                else s.control.setPaidUntil(id, r.until)
                s.control.adminLog("Registró un pago", "negocio $id hasta ${r.until}" + if (r.months > 0) " · ${r.months} meses" else "")
                call.respond(s.entitlements(id))
            }
            post("/negocios/{id}/prueba") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong(); val r = call.receive<TrialDays>()
                s.control.extendTrial(id, r.days.coerceIn(1, 365)); s.control.adminLog("Extendió la prueba", "negocio $id · ${r.days} días")
                call.respond(s.entitlements(id))
            }
            post("/negocios/{id}/suspender") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong(); val r = call.receive<Suspend>()
                s.control.setSuspended(id, r.suspended, r.reason)
                s.control.adminLog(if (r.suspended) "Suspendió" else "Reactivó", "negocio $id" + if (r.suspended) " · " + Suspension.label(Suspension.reason(r.reason)) else "")
                call.respond(s.entitlements(id))
            }
            // Borrar un negocio (pruebas o cuentas repetidas): hay que escribir su nombre, y uno con pagos no se borra (se suspende).
            // Su base no se pierde: se aparta en la carpeta de datos ("borrado-negocio-…") y las copias de la noche se quedan.
            post("/negocios/{id}/borrar") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong()
                val b = s.control.business(id) ?: throw ApiError(HttpStatusCode.NotFound, "Ese negocio no existe")
                val r = call.receive<DeleteBusiness>()
                if (r.confirm.trim().lowercase() != b.name.trim().lowercase()) throw ApiError(HttpStatusCode.BadRequest, "Escribe el nombre del negocio tal como aparece para confirmar")
                if (s.control.hasApprovedPayments(id)) throw ApiError(HttpStatusCode.Conflict, "Este negocio tiene pagos registrados: suspéndelo en vez de borrarlo")
                s.control.deleteBusiness(id)
                runCatching { s.tenants.retire(id) }
                s.control.adminLog("Borró un negocio", "negocio $id · ${b.name}")
                call.respond(Message(message = "${b.name} se borró"))
            }
            // Cambiar el nombre del negocio: en la base central y en la configuración del negocio (le llega a sus equipos).
            put("/negocios/{id}/nombre") {
                s.requireAdmin(call)
                s.editBusiness(call.parameters["id"]!!.toLong(), BusinessEdit(name = call.receive<RenameRequest>().name))
                call.respond(Message(message = "Nombre cambiado"))
            }
            // Ficha → Editar datos: nombre, tipo, dueño, correo, WhatsApp, teléfono y RNC (solo lo que cambió). Ver [editBusiness].
            put("/negocios/{id}/datos") {
                s.requireAdmin(call)
                call.respond(s.editBusiness(call.parameters["id"]!!.toLong(), call.receive<BusinessEdit>()))
            }
            // Cambiar el tipo de negocio (p. ej. de Farmacia a Supermercado): base central, configuración y módulos del negocio.
            put("/negocios/{id}/tipo") {
                s.requireAdmin(call)
                val r = call.receive<TypeChange>()
                call.respond(s.editBusiness(call.parameters["id"]!!.toLong(), BusinessEdit(type = r.type, plan = r.plan, removeExtras = r.removeExtras)))
            }
            // Los módulos que existen, con su nombre: el panel arma los interruptores con esta lista (uno nuevo aparece solo).
            get("/modulos") {
                s.requireAdmin(call)
                call.respond(Modules.all.filter { it !in Modules.retired }.map { ModuleInfo(it, Modules.label(it), it in Modules.always, Modules.descriptions[it].orEmpty(), Modules.kinds[it].orEmpty()) })
            }
            // Inicio del panel: lo que pagan al mes los negocios al día, contra el mes pasado.
            get("/inicio") { s.requireAdmin(call); call.respond(s.panelHome()) }
            post("/negocios/{id}/modulos") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong(); val r = call.receive<ModuleChange>()
                if (r.module !in Modules.all) throw ApiError(HttpStatusCode.BadRequest, "Ese módulo no existe")
                if (r.monthly < 0) throw ApiError(HttpStatusCode.BadRequest, "Revisa el precio")
                if (r.add) { s.control.addExtraModule(id, r.module, r.monthly); s.switchOnModule(id, r.module) } else s.control.removeExtraModule(id, r.module)
                s.control.adminLog(if (r.add) "Agregó un módulo" else "Quitó un módulo", "negocio $id · ${r.module}")
                call.respond(s.entitlements(id))
            }
            get("/negocios/{id}/equipos") { s.requireAdmin(call); call.respond(s.control.devices(call.parameters["id"]!!.toLong())) }
            post("/negocios/{id}/equipos/{eq}/quitar") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong()
                s.control.revokeDevice(id, call.parameters["eq"]!!); s.control.adminLog("Quitó un equipo", "negocio $id · ${call.parameters["eq"]}")
                runCatching { s.tenants.repo(id).applyLocal(Op.ReleaseFiscalBlocks(call.parameters["eq"]!!), "Administración", "Nube") }
                s.fiscalPoke(id)
                call.respond(Message(message = "El equipo ya no tiene acceso"))
            }
            get("/negocios/{id}/respaldo") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong()
                val f = s.tenants.backup(id)
                s.control.adminLog("Descargó un respaldo", "negocio $id")
                call.response.headers.append("Content-Disposition", "attachment; filename=\"negocio-$id-${java.time.LocalDate.now(Tenants.ZONE)}.db\"")
                try { call.respondFile(f) } finally { f.delete() }
            }
            // ---------- Copias (2.7a) ----------
            get("/copias") { s.requireAdmin(call); call.respond(s.backupsOrFail().state()) }
            post("/copias/ahora") {
                s.requireAdmin(call)
                val b = s.backupsOrFail()
                if (b.state().running) throw ApiError(HttpStatusCode.Conflict, "Ya se están haciendo las copias")
                Thread({ runCatching { b.runAll(s.control.allBusinesses().map { it.id }) } }, "copias-ahora").apply { isDaemon = true }.start()
                s.control.adminLog("Pidió hacer las copias ahora", "")
                call.respond(Message(message = "Haciendo las copias: tarda unos minutos"))
            }
            post("/copias/probar") {
                s.requireAdmin(call)
                val msg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { s.backupsOrFail().testCloud() }.getOrElse { throw ApiError(HttpStatusCode.BadGateway, it.message ?: "Spaces no respondió") }
                }
                call.respond(Message(message = msg))
            }
            get("/negocios/{id}/ficha") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong()
                val sub = s.control.subscription(id)
                call.respond(AdminBusinessFile(s.control.paymentsOf(id, 24), s.control.appErrorGroupsOf(id),
                    sub?.scheduledPlan.orEmpty(), sub?.scheduledPlan?.let { sub.paidUntil }))
            }
            get("/negocios/{id}/copias") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong()
                call.respond(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { s.backupsOrFail().list(id) })
            }
            post("/negocios/{id}/restaurar") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong()
                val r = call.receive<RestoreRequest>()
                if (r.confirm != "RESTAURAR") throw ApiError(HttpStatusCode.BadRequest, "Escribe RESTAURAR para confirmar")
                val msg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { s.backupsOrFail().restore(id, r.day, r.fromCloud) }.getOrElse { throw ApiError(HttpStatusCode.BadRequest, it.message ?: "No se pudo restaurar") }
                }
                s.control.adminLog("Restauró un negocio", "negocio $id · copia del ${r.day}${if (r.fromCloud) " (Spaces)" else ""}")
                call.respond(Message(message = msg))
            }
            post("/cuentas/{id}/restablecer") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!.toLong()
                val acc = s.control.account(id) ?: throw ApiError(HttpStatusCode.NotFound, "Esa cuenta no existe")
                val temp = "Vp" + Secure.digits(4) + Secure.token(6).filter { it.isLetterOrDigit() }.take(6) + "x"
                s.control.setPassword(id, Secure.hashPassword(temp), mustChange = true)
                s.control.adminLog("Restableció una contraseña", acc.email)
                call.respond(TempPassword(acc.email, temp))
            }
            get("/planes") { s.requireAdmin(call); call.respond(s.control.plans()) }
            // Los módulos que se pueden poner en un plan, con su nombre (el editor de planes del panel se arma con esto).
            post("/planes/{id}/precios") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!; val r = call.receive<PlanPrices>()
                if (s.control.setPlanPrices(id, r.monthly, r.yearly) == 0) throw ApiError(HttpStatusCode.NotFound, "Ese plan no existe")
                s.control.adminLog("Cambió precios", "$id: ${r.monthly}/${r.yearly}")
                call.respond(s.control.plans())
            }
            post("/planes/{id}/limites") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!; val r = call.receive<PlanLimits>()
                if (r.maxDevices < 1 || r.maxUsers < 0 || r.maxBranches < 0) throw ApiError(HttpStatusCode.BadRequest, "Revisa los límites")
                if (s.control.setPlanLimits(id, r.maxDevices, r.maxUsers, r.maxBranches) == 0) throw ApiError(HttpStatusCode.NotFound, "Ese plan no existe")
                if (r.maxPhotosMb >= 0) s.control.setPlanPhotos(id, r.maxPhotosMb)
                s.control.adminLog("Cambió los límites de un plan", "$id: ${r.maxDevices} equipos, ${r.maxUsers} usuarios, ${r.maxBranches} sucursales")
                call.respond(s.control.plans())
            }
            post("/planes") {
                s.requireAdmin(call)
                val r = call.receive<NewPlan>()
                val name = r.name.trim().take(40)
                if (name.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe el nombre del plan")
                val base = java.text.Normalizer.normalize(name.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifBlank { "plan" }
                var id = base; var n = 2
                val all = s.control.allPlanIds()
                while (id in all) id = "$base-${n++}"
                s.control.createPlan(id, name, r.kind.takeIf { it in PlanKinds.SPECIAL } ?: PlanKinds.GENERAL)
                s.control.adminLog("Creó un plan", "$id · $name")
                call.respond(s.control.plans())
            }
            post("/planes/{id}/datos") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!; val r = call.receive<PlanData>()
                if (r.name.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe el nombre del plan")
                if (s.control.setPlanInfo(id, r.name.trim().take(40), r.description.trim().take(200), r.public) == 0) throw ApiError(HttpStatusCode.NotFound, "Ese plan no existe")
                if (r.kind != null || r.recommended != null) {
                    val cur = s.control.plan(id)
                    s.control.setPlanKind(id, r.kind?.takeIf { it in PlanKinds.SPECIAL } ?: if (r.kind != null) PlanKinds.GENERAL else cur?.kind ?: PlanKinds.GENERAL, r.recommended ?: cur?.recommended ?: false)
                }
                s.control.adminLog("Cambió un plan", "$id: ${r.name}${if (r.public) "" else " (oculto al crear cuenta)"}")
                call.respond(s.control.plans())
            }
            post("/planes/{id}/modulos") {
                s.requireAdmin(call)
                val id = call.parameters["id"]!!; val r = call.receive<PlanModule>()
                if (r.module !in Modules.all) throw ApiError(HttpStatusCode.BadRequest, "Ese módulo no existe")
                if (s.control.plan(id) == null) throw ApiError(HttpStatusCode.NotFound, "Ese plan no existe")
                if (r.module == Modules.SALES && !r.include) throw ApiError(HttpStatusCode.BadRequest, "Ventas va en todos los planes")
                s.control.setPlanModule(id, r.module, r.include)
                s.control.adminLog(if (r.include) "Agregó un módulo a un plan" else "Quitó un módulo de un plan", "$id · ${r.module}")
                call.respond(s.control.plans())
            }
            // ---------- Cobros (2.8) ----------
            get("/cobros") { s.requireAdmin(call); call.respond(s.billing.admin()) }
            get("/cobros/{id}/comprobante") {
                s.requireAdmin(call)
                val f = s.billing.receiptFile(call.parameters["id"]!!.toLong()) ?: throw ApiError(HttpStatusCode.NotFound, "No hay comprobante")
                call.respondStored(f)
            }
            post("/cobros/{id}/aprobar") {
                s.requireAdmin(call)
                val p = s.billing.approveFromPanel(call.parameters["id"]!!.toLong())
                s.control.adminLog("Aprobó un pago", "${p.businessName} · ${Billing.money(p.amount)}")
                call.respond(p)
            }
            // Pago en línea sin terminar: se le pregunta al banco (CardNET o PayPal) cómo quedó.
            post("/cobros/{id}/verificar") {
                s.requireAdmin(call)
                call.respond(s.billing.verify(call.parameters["id"]!!.toLong()))
            }
            post("/cobros/{id}/rechazar") {
                s.requireAdmin(call)
                val p = s.billing.reject(call.parameters["id"]!!.toLong(), call.receive<Message>().message)
                s.control.adminLog("Rechazó un pago", "${p.businessName} · ${Billing.money(p.amount)}")
                call.respond(p)
            }
            // Renovaciones automáticas (Cobros 2): interruptor, reintentar y mandar el enlace de pago.
            post("/cobros/auto") {
                s.requireAdmin(call)
                val on = call.receive<AutoRenewSwitch>().on
                s.autoRenew.setOn(on)
                s.control.adminLog(if (on) "Encendió el cobro automático" else "Apagó el cobro automático", "")
                call.respond(s.billing.admin())
            }
            post("/cobros/auto/{negocio}/reintentar") {
                s.requireAdmin(call)
                val biz = call.parameters["negocio"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Negocio no válido")
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { s.autoRenew.retry(biz) }
                s.control.adminLog("Reintentó un cobro automático", "${s.control.business(biz)?.name.orEmpty()} · $r")
                call.respond(Message(message = when (r) { "cobrado" -> "Se cobró: el plan quedó extendido"; "practica" -> "Cobro de práctica: no se cobró nada"
                    "fallo" -> "No pasó: el banco no lo aprobó"; else -> "El banco no respondió: se le pregunta antes de volver a cobrar" }))
            }
            post("/cobros/auto/{negocio}/enlace") {
                s.requireAdmin(call)
                val biz = call.parameters["negocio"]?.toLongOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Negocio no válido")
                val to = s.autoRenew.sendLink(biz, call.siteOrigin())
                s.control.adminLog("Envió el enlace de pago", "${s.control.business(biz)?.name.orEmpty()} · $to")
                call.respond(Message(message = "Enlace enviado a $to"))
            }
            post("/cobros/ajustes") {
                s.requireAdmin(call)
                val r = call.receive<BillingSettings>()
                s.billing.saveSettings(r)
                s.tasa.savePanel(r.rateAuto, r.rateSource, r.rateMargin)
                s.control.adminLog("Cambió los ajustes de cobro", "")
                call.respond(s.billing.admin())
            }
            // Tasa del dólar: "Usar X" o "Seguir con Y" cuando la tasa leída saltó 5 % o más.
            post("/cobros/tasa") {
                s.requireAdmin(call)
                val use = call.receive<TasaDecision>().use
                s.tasa.decidePanel(use)
                s.control.adminLog(if (use) "Usó la tasa del dólar nueva" else "Siguió con la tasa del dólar de antes", "RD$ " + com.vitrinapos.data.TasaDolar.rateText(s.billing.rate()))
                call.respond(s.billing.admin())
            }

            // ---------- Vigilancia (2.7g) ----------
            get("/vigilancia") { s.requireAdmin(call); call.respond(s.monitor.vigilance()) }
            post("/vigilancia/revisar") {
                s.requireAdmin(call); s.monitor.refreshFiscal()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { s.monitor.check() }
                call.respond(s.monitor.vigilance())
            }
            post("/vigilancia/correo") {
                s.requireAdmin(call)
                val r = call.receive<AlertEmail>()
                s.monitor.setEmail(r.email); s.control.adminLog("Cambió el correo de las alertas", r.email.trim())
                call.respond(s.monitor.vigilance())
            }
            post("/vigilancia/avisos") {
                s.requireAdmin(call)
                val r = call.receive<AlertKind>()
                s.monitor.setKind(r.kind, r.on)
                call.respond(s.monitor.vigilance())
            }
            post("/vigilancia/prueba") {
                s.requireAdmin(call)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { s.monitor.sendTest() }
                call.respond(s.monitor.vigilance())
            }
            post("/vigilancia/caida") {
                // El vigía de afuera (instalador) anota una caída cuando el servidor vuelve.
                s.requireAdmin(call)
                val r = call.receive<Outage>()
                s.control.addPastAlert("caida", "El servidor no respondía", "Volvió a funcionar.", r.from, r.to)
                call.respond(Message(message = "Anotado"))
            }
            get("/errores") {
                s.requireAdmin(call)
                call.respond(s.control.appErrorGroups(resolved = call.request.queryParameters["resueltos"] == "1"))
            }
            get("/errores/{huella}") {
                s.requireAdmin(call)
                call.respond(s.control.appErrorDetail(call.parameters["huella"]!!) ?: throw ApiError(HttpStatusCode.NotFound, "Ese error no existe"))
            }
            post("/errores/{huella}/resolver") {
                s.requireAdmin(call)
                s.control.resolveAppError(call.parameters["huella"]!!)
                call.respond(Message(message = "Marcado como resuelto"))
            }
            // ---------- Versión mínima obligatoria ----------
            suspend fun latest(): String? = runCatching { s.latestPublished() }.getOrNull()?.also { s.latestSeen = it }
            get("/version-minima") { s.requireAdmin(call); call.respond(s.minVersionAdmin(latest())) }
            post("/version-minima") {
                s.requireAdmin(call)
                val r = call.receive<MinVersionSave>()
                val latest = latest()
                val warning = s.saveMinVersion(r, latest)
                call.respond(s.minVersionAdmin(latest, warning))
            }
            get("/versiones") { s.requireAdmin(call); call.respond(s.versionsView()) }
            // ---------- Temporadas ----------
            temporadasAdmin(s) { s.requireAdmin(it) }
            get("/actividad") {
                s.requireAdmin(call)
                val names = s.control.allBusinesses().associate { it.id to it.name }
                val plans = s.control.plans().associate { it.id to it.name }
                call.respond(s.control.adminActivity(500).map { PanelActivity.render(it.first, it.second, it.third, names, plans) })
            }
        }
    }
}
