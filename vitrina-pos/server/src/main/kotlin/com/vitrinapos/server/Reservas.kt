package com.vitrinapos.server

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BookingConf
import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingSource
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Clock
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Therapists
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.data.WashItems
import com.vitrinapos.data.WashPrices
import com.vitrinapos.data.WashStatus
import com.vitrinapos.data.Washes
import com.vitrinapos.db.Booking
import com.vitrinapos.db.PayLink
import com.vitrinapos.db.Payment
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.ErrorBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.host
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receive
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.respondRedirect
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// ================= Reservas en línea: la página pública de cada negocio =================
// La página (HTML y JS sin nada de afuera) pide sus datos a /v1/reservas/<enlace>/…; las reservas entran como una
// operación más del negocio (con sus reglas: horas libres, cupo, límite por teléfono) y llegan a los equipos como
// cualquier otro cambio.

@Serializable data class PubService(val id: Long, val name: String, val price: Long, val prices: Map<String, Long> = emptyMap(), val minutes: Int = 0,
    /** Masajes (95): los extras del masaje ("¿Le agregas algo?"). */
    val extras: List<PubExtra> = emptyList())
@Serializable data class PubKind(val kind: String, val title: String, val services: List<PubService>, val therapists: List<String> = emptyList())
@Serializable data class PubDay(val date: String, val weekday: String, val day: Int, val open: Boolean)
@Serializable data class PubVehicle(val key: String, val label: String)
@Serializable data class PubInfo(
    val slug: String, val name: String, val initials: String, val tagline: String, val address: String, val whatsapp: String, val maps: String,
    val hours: String, val openNow: String, val kinds: List<PubKind>, val vehicles: List<PubVehicle>, val days: List<PubDay>,
    val token: String, val confirm: Boolean, val currency: String, val deposit: PubDeposit? = null,
    /** Reservas separadas: el módulo de esta página (WASH o SPA) y su color (el degradado de la cabecera). */
    val kind: String = "", val color: String = "", val colorDark: String = "", val colorLight: String = "",
)
/** Depósito que se paga en línea al reservar. */
@Serializable data class PubDeposit(val pct: Int, val min: Long, val cancelHours: Int, val provider: String, val practice: Boolean, val paypal: Boolean = false, val rate: Long = 0)
@Serializable data class PubLine(val name: String, val price: Long)
/** Página de un enlace de pago. [state]: OPEN, PAID, CANCELLED o EXPIRED. [left]: lo que todavía debe (cuenta por cobrar, ya pagado). */
@Serializable data class PubLink(
    val code: String, val business: String, val whatsapp: String, val currency: String, val concept: String, val lines: List<PubLine>,
    val client: String, val amount: Long, val expires: String, val state: String, val payBy: String, val practice: Boolean,
    val card: String = "", val authCode: String = "", val paidAt: String = "", val left: Long? = null, val payNote: String = "",
    val paypalUsd: Long = 0, val cardOffered: Boolean = true, val paidUsd: Long = 0,
)
@Serializable data class PubSlot(val startAt: Long, val label: String, val free: Boolean)
@Serializable data class PubBookingReq(
    val kind: String, val startAt: Long, val services: List<Long>, val name: String, val phone: String, val plate: String = "",
    val vehicleType: String = "", val therapist: String = "", val note: String = "", val website: String = "", val token: String = "",
    /** Masajes (95): los extras que eligió. */
    val extras: List<Long> = emptyList(),
)
@Serializable data class PubLive(val turn: String, val stage: String, val ahead: Int, val ready: Boolean)
@Serializable data class PubBooking(
    val code: String, val secret: String, val kind: String, val status: String, val statusLabel: String, val startAt: Long, val whenText: String,
    val name: String, val plate: String, val vehicle: String, val services: List<String>, val total: Long, val therapist: String,
    val live: PubLive? = null, val canChange: Boolean, val business: String, val whatsapp: String, val currency: String, val slug: String,
    val lines: List<PubLine> = emptyList(),
    // Depósito en línea: cuánto, cuánto se pagó y hasta cuándo se guarda la hora mientras paga.
    val deposit: Long = 0, val paid: Long = 0, val rest: Long = 0, val holdUntil: Long = 0, val payBy: String = "", val practice: Boolean = false,
    /** Por qué no pasó el último intento (para que pruebe con otra tarjeta). */
    val payNote: String = "", val payCard: String = "",
    /** Qué pasa con el depósito de una reserva cancelada: TO_REFUND, REFUNDED o KEPT. */
    val refund: String = "", val cancelBefore: String = "", val cancelAt: Long = 0,
    /** PayPal: cuánto sería el depósito en dólares (0 = no se ofrece), si se ofrece tarjeta, y lo pagado en dólares. */
    val paypalUsd: Long = 0, val cardOffered: Boolean = true, val paidUsd: Long = 0,
    /** Reservas separadas: el color de la página del módulo de la reserva (la reserva se ve con lo suyo, venga del enlace que venga). */
    val colorDark: String = "", val colorLight: String = "",
)
@Serializable data class PubMove(val startAt: Long)
/** Un turno en la pantalla de la TV: sin nombres y con la placa tapada. */
@Serializable data class PubTurn(val turn: String, val plate: String, val detail: String, val late: Boolean = false)
@Serializable data class PubScreen(val name: String, val clock: String, val washing: List<PubTurn>, val next: List<PubTurn>, val ready: List<PubTurn>)
/** Seguimiento en vivo de un ticket del lavadero (el QR del ticket impreso). */
@Serializable data class PubTicket(
    val turn: String, val plate: String, val vehicle: String, val stage: String, val step: Int, val ahead: Int, val waitMin: Int,
    val leftMin: Int, val ready: Boolean, val delivered: Boolean, val cancelled: Boolean, val business: String, val whatsapp: String,
)

/** Carnet del socio del lavadero (su enlace, con clave). */
@Serializable data class PubCard(
    val code: String, val business: String, val plan: String, val name: String, val plates: List<String>, val monthly: Boolean,
    val washes: Int, val used: Int, val paidUntil: Long, val untilText: String, val state: String, val whatsapp: String,
)

/** Los negocios que reciben reservas y lo que se puede reservar en cada uno. */
class Reservas(private val s: VitrinaServer) {
    private val log = org.slf4j.LoggerFactory.getLogger("reservas")
    val pay get() = s.pay
    private val pageLimit = RateLimiter(90)
    /** Reservas nuevas por dirección: pocas por hora (una persona no hace diez). */
    private val bookLimit = RateLimiter(6, 3_600_000)
    private val changeLimit = RateLimiter(20)

    /**
     * El negocio de un enlace. [kind]: el módulo cuya página tiene ese enlace (null = es solo el enlace del negocio, o el de
     * una página que ya cambió de enlace). [name]: el nombre que sale en esa página.
     */
    private class Biz(val id: Long, val name: String, val repo: Repository, val settings: AppSettings, val kind: String?, val business: String = name) {
        val conf: BookingConf? get() = kind?.let { Bookings.conf(settings, it) }
        /** El módulo de cada reserva se ve con su página (su nombre, su color, sus reglas). */
        fun confOf(k: String) = Bookings.conf(settings, k)
        fun nameOf(k: String) = confOf(k).name.ifBlank { business }
        fun slugOf(k: String) = confOf(k).slug.takeIf { it.isNotBlank() && Bookings.moduleOn(settings, k) } ?: settings.bookingSlug
    }

    private fun businessOf(clean: String): Long? = s.control.bookingBusiness(clean) ?: lazySlug(clean)

    /**
     * Negocio de antes que todavía no tiene anotado en la nube el enlace nuevo de su otro módulo ("<enlace>-spa" o
     * "<enlace>-lavado", que salen solos al separar las páginas): se anota la primera vez que alguien lo abre.
     */
    private fun lazySlug(clean: String): Long? {
        val base = listOf("-spa", "-lavado").firstOrNull { clean.endsWith(it) }?.let { clean.removeSuffix(it) } ?: return null
        val id = s.control.bookingBusiness(base) ?: return null
        if (!s.tenants.exists(id)) return null
        runCatching { syncSlugs(id, s.tenants.repo(id)) }.onFailure { log.warn("Reservas: no se anotaron los enlaces del negocio {}", id, it) }
        return s.control.bookingBusiness(clean)
    }

    /** [taking] = para reservar (la página tiene que estar recibiendo); para ver o cancelar una reserva basta con el enlace. */
    private fun biz(slug: String, taking: Boolean = true): Biz {
        val clean = slug.trim().lowercase()
        val id = businessOf(clean) ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace de reservas no existe")
        val b = s.control.business(id) ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace de reservas no existe")
        val ent = s.entitlements(id)
        val state = PlanState.valueOf(ent.state)
        // Se lee la tabla, no el flujo: un cambio recién guardado (la clave de la TV) se ve al instante.
        if (!taking) {
            val repo = s.tenants.repo(id); pay.sweepLocal(repo); val st = repo.currentSettings()
            val kind = Bookings.kindOfSlug(st, clean)
            val business = st.businessName.ifBlank { b.name }
            return Biz(id, kind?.let { Bookings.conf(st, it).name.ifBlank { business } } ?: business, repo, st, kind, business)
        }
        if (b.suspended || state == PlanState.SUSPENDED || state == PlanState.READ_ONLY)
            throw ApiError(HttpStatusCode.Gone, "Este negocio no está recibiendo reservas por internet ahora")
        val repo = s.tenants.repo(id)
        // Las horas guardadas de pagos que nadie terminó se sueltan antes de mostrar horas libres.
        pay.sweepLocal(repo)
        val st = repo.currentSettings()
        // Una página = un módulo: el enlace dice cuál (el lavadero nunca ve lo de masajes, ni al revés).
        val kind = Bookings.kindOfSlug(st, clean) ?: throw ApiError(HttpStatusCode.Gone, "Este negocio no está recibiendo reservas por internet ahora")
        if (!kindTaking(st, ent, kind)) throw ApiError(HttpStatusCode.Gone, "Este negocio no está recibiendo reservas por internet ahora")
        val business = st.businessName.ifBlank { b.name }
        return Biz(id, Bookings.conf(st, kind).name.ifBlank { business }, repo, st, kind, business)
    }

    /** ¿La página de [kind] está recibiendo? (encendida, con su módulo y con las reservas en el plan). */
    private fun kindTaking(st: AppSettings, ent: Entitlements, kind: String): Boolean {
        val module = if (kind == BookingKind.WASH) Modules.CARWASH else Modules.SPA
        return Bookings.conf(st, kind).on && Bookings.moduleOn(st, kind) && module in ent.modules && Modules.BOOKING in ent.modules
    }

    // ---------- Los enlaces de cada página en la nube ----------

    /** Los enlaces del negocio: el suyo de siempre y el de la página de cada módulo encendido. */
    private fun slugsOf(st: AppSettings): Map<String, String> = buildMap {
        put("", st.bookingSlug)
        BookingKind.all.sorted().reversed().forEach { k -> if (Bookings.moduleOn(st, k)) put(k, Bookings.conf(st, k).slug) }
    }

    /**
     * Antes de guardar los ajustes: los enlaces nuevos de las páginas tienen que estar bien escritos, no repetirse entre
     * el lavadero y masajes, y no ser de otro negocio.
     */
    fun checkSlugs(biz: Long, repo: Repository, values: Map<String, String>) {
        val now = repo.currentSettings()
        val after = AppSettings.fromMap(now.toMap() + values)
        val kinds = BookingKind.all.filter { k -> Bookings.settingKey(k) in values && Bookings.moduleOn(after, k) }
        for (k in kinds) {
            val c = Bookings.parse(values.getValue(Bookings.settingKey(k))) ?: throw ApiError(HttpStatusCode.UnprocessableEntity, "Los ajustes de la página no son válidos")
            if (c.slug.isBlank()) { if (c.on) throw ApiError(HttpStatusCode.UnprocessableEntity, "Ponle un enlace a la página de ${BookingKind.label(k).lowercase()}"); continue }
            val clean = Bookings.slug(c.slug)
            if (clean != c.slug || clean.length < 3 || clean in Bookings.reservedSlugs)
                throw ApiError(HttpStatusCode.UnprocessableEntity, "El enlace debe tener de 3 a 40 letras o números, sin espacios ni acentos (puedes usar guiones)")
            s.control.bookingBusiness(clean)?.let { other ->
                if (other != biz) throw ApiError(HttpStatusCode.Conflict, "Ese enlace ya lo usa otro negocio. Prueba con otro.")
            }
        }
        val w = Bookings.conf(after, BookingKind.WASH).slug
        if (after.modCarwash && after.modSpa && w.isNotBlank() && w == Bookings.conf(after, BookingKind.SPA).slug)
            throw ApiError(HttpStatusCode.UnprocessableEntity, "El lavadero y masajes necesitan enlaces distintos")
    }

    /**
     * Anota en la nube los enlaces del negocio. Si el enlace que le tocó solo a un módulo al separar las páginas
     * ("<enlace>-spa") ya lo tiene otro negocio, se le pone otro libre ("<enlace>-spa-2"…) y se guarda (llega a los equipos).
     */
    fun syncSlugs(biz: Long, repo: Repository) {
        repeat(3) {
            val st = repo.currentSettings()
            if (s.control.syncBookingSlugs(biz, slugsOf(st)) == null) return
            val fix = mutableMapOf<String, String>()
            for (k in BookingKind.all) {
                val c = Bookings.conf(st, k)
                val taken = Bookings.moduleOn(st, k) && c.slug.isNotBlank() && s.control.bookingBusiness(c.slug).let { it != null && it != biz }
                val free = if (taken) (2..50).map { "${c.slug.take(36)}-$it" }.first { s.control.bookingBusiness(it).let { o -> o == null || o == biz } } else c.slug
                fix[Bookings.settingKey(k)] = Bookings.encode(c.copy(slug = free))
            }
            if (BookingKind.all.none { k -> Bookings.conf(st, k).slug != Bookings.parse(fix.getValue(Bookings.settingKey(k)))?.slug }) return
            repo.applyLocalOnce(Op.SaveSettings(fix), "Nube", "Nube", MAIN_BRANCH, opId = UUID.randomUUID().toString())
        }
    }

    private fun limit(call: ApplicationCall, l: RateLimiter, key: String) {
        if (!l.allow("$key:" + call.ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
    }

    // ---------- Ficha contra robots: se da con la página y se pide al reservar (ni muy rápido ni muy viejo) ----------

    private fun sign(text: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(s.config.tokenSecret, "HmacSHA256"))
        return mac.doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }

    fun token(slug: String, now: Long = System.currentTimeMillis()) = "$now.${sign("reserva|$slug|$now")}"

    private fun checkToken(slug: String, token: String, now: Long = System.currentTimeMillis()) {
        val at = token.substringBefore('.').toLongOrNull()
        val ok = at != null && Secure.same(token.substringAfter('.'), sign("reserva|$slug|$at")) && now - at in 3_000..6 * 3_600_000L
        if (!ok) throw ApiError(HttpStatusCode.BadRequest, "La página se quedó abierta mucho tiempo. Recárgala e inténtalo otra vez.")
    }

    // ---------- Datos de la página ----------

    suspend fun info(slug: String): PubInfo {
        val b = biz(slug)
        val st = b.settings
        val kind = b.kind!!
        val c = b.conf!!
        val now = Time.now()
        // Solo lo de este módulo: en la de masajes, los servicios marcados "Se reserva en Masajes"; en la del lavadero, los de precios por vehículo.
        val services = b.repo.bookableServices(kind).map { p ->
            if (kind == BookingKind.WASH) {
                val w = WashPrices.parse(p.washPrices) ?: WashPrices()
                PubService(p.id, p.name, w.priceFor(VehicleType.CARRO, p.price), VehicleType.entries.associate { it.name to w.priceFor(it, p.price) }, w.minutes)
            } else PubService(p.id, p.name, p.price, minutes = Bookings.spaMinutes(p.name), extras = ReservasExtras.of(b.repo, p.id))
        }
        if (services.isEmpty()) throw ApiError(HttpStatusCode.Gone, "Este negocio todavía no tiene servicios para reservar")
        val all = listOf(PubKind(kind, if (kind == BookingKind.WASH) "Lavado de vehículos" else "Masajes", services,
            if (kind == BookingKind.SPA) Therapists.parse(st.spaTherapists).map { it.name } else emptyList()))
        val today = Time.startOfDay(now)
        val names = listOf("Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom")
        val days = (0 until c.maxDays.coerceIn(1, 90) + 1).map { i ->
            val d = Time.local(Time.addDays(today, i)).date
            PubDay(d.toString(), if (i == 0) "Hoy" else names[d.dayOfWeek.ordinal], d.dayOfMonth, Bookings.dayOpen(c, d, now))
        }
        val (open, close) = Bookings.hours(c)
        val t = Time.local(now)
        val m = t.hour * 60 + t.minute
        val openToday = Bookings.dayNumber(t.date.dayOfWeek) in Bookings.days(c.days) && m in open until close
        val sw = Bookings.swatch(c.color, kind)
        return PubInfo(
            c.slug, b.name, b.name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() },
            st.businessTagline, st.address, com.vitrinapos.data.whatsappNumber(st.phone, st.whatsappCountry) ?: "", Bookings.mapsUrl(st, kind),
            "${Bookings.daysLabel(Bookings.days(c.days))} ${Clock.label(open)} – ${Clock.label(close)}",
            if (openToday) "Abierto · cierra ${Clock.label(close)}" else "Cerrado ahora",
            all, VehicleType.entries.map { PubVehicle(it.name, it.label) }, days, token(c.slug), c.confirm, st.currencySymbol,
            if (Bookings.depositOn(st, kind)) Payments.depositProvider(st).let { PubDeposit(c.depositPct, c.depositMin, c.cancelHours, it?.let { p -> Payments.providerName(p) }.orEmpty(),
                it == Payments.PRACTICE, Payments.depositPaypal(st), st.payPaypalRate) } else null,
            kind, sw.key, sw.dark, sw.light,
        )
    }

    suspend fun slots(slug: String, kind: String, date: String, services: List<Long>, therapist: String, extras: List<Long> = emptyList()): List<PubSlot> {
        val b = biz(slug)
        if (kind != b.kind) throw ApiError(HttpStatusCode.BadRequest, "Tipo de reserva no válido")
        val d = runCatching { kotlinx.datetime.LocalDate.parse(date) }.getOrNull() ?: throw ApiError(HttpStatusCode.BadRequest, "Fecha no válida")
        return b.repo.bookingSlots(kind, d, services.take(10), therapist.take(60), extras = extras).map { PubSlot(it.startAt, it.label, it.free) }
    }

    suspend fun create(call: ApplicationCall, slug: String, r: PubBookingReq): PubBooking {
        val b = biz(slug)
        // Campo escondido que solo llenan los robots.
        if (r.website.isNotBlank()) throw ApiError(HttpStatusCode.BadRequest, "No se pudo reservar")
        checkToken(b.conf!!.slug, r.token)
        limit(call, bookLimit, "reserva:${b.id}")
        // Desde la página de masajes solo se reserva un masaje (y desde la del lavadero, solo un lavado).
        if (r.kind != b.kind) throw ApiError(HttpStatusCode.BadRequest, "Tipo de reserva no válido")
        // Clientes que faltan (94): no dejarlo reservar en línea, o pedirle el depósito aunque la página no lo pida.
        val forced = ReservasFaltas.forceDeposit(b.repo, r.kind, r.phone)
        // La tarjeta (si su cuenta está lista) o PayPal; el cliente elige al pagar.
        val provider = if (!Bookings.depositOn(b.settings, r.kind) && !forced) null else Payments.depositProvider(b.settings)?.takeIf { it == Payments.PRACTICE || pay.creds(b.repo, it) != null }
            ?: paypalProvider(b).takeIf { Payments.depositPaypal(b.settings) }
        if (forced && provider == null) throw ReservasFaltas.blocked()
        val op = Op.CreateBooking(
            r.kind, r.startAt, r.services.take(10), r.name.take(80), r.phone.take(30), r.vehicleType.take(20), r.plate.take(12),
            r.therapist.take(60), r.note.take(300), BookingSource.WEB, "Página de reservas", withDeposit = provider != null, extras = r.extras.take(10),
        )
        val (result, _) = b.repo.applyLocalOnce(op, "Página de reservas", "Página de reservas", MAIN_BRANCH, opId = UUID.randomUUID().toString())
        val id = result.toString().trim('"').toLong()
        val bk = b.repo.bookingById(id) ?: throw ApiError(HttpStatusCode.InternalServerError, "No se pudo reservar")
        if (provider != null && bk.deposit > 0) startDeposit(b, bk, provider, if (provider == Payments.PAYPAL || Payments.depositProvider(b.settings) == null) usdOf(b, bk.deposit) else 0)
        // Masajes: "Cita agendada" por WhatsApp automático (si está encendido y el cliente aceptó avisos), de fondo.
        bk.appointmentId?.let { appt -> s.background.run("cita-agendada") { s.tenants.use(b.id) { r -> runCatching { s.citas.booked(b.id, r, appt, "Página de reservas") } } } }
        return view(b, b.repo.bookingById(id)!!)
    }

    /** PayPal de verdad si el negocio lo conectó; si no, la práctica (con el monto en dólares). */
    private fun paypalProvider(b: Biz): String? = when {
        pay.paypalKeysOf(b.repo) != null -> Payments.PAYPAL
        b.settings.payPractice -> Payments.PRACTICE
        else -> null
    }
    private fun usdOf(b: Biz, amount: Long) = Payments.usd(amount, b.settings.payPaypalRate)

    /** Un intento de pago del depósito (cada vez que el cliente toca "Pagar" se abre uno nuevo). */
    private fun startDeposit(b: Biz, bk: Booking, provider: String, usd: Long = 0): Payment {
        val env = if (provider == Payments.PRACTICE) Payments.PRACTICE else pay.creds(b.repo, provider)?.env
            ?: throw ApiError(HttpStatusCode.Gone, "Este negocio no tiene el cobro en línea listo. Escríbele por WhatsApp.")
        val pid = pay.start(b.id, b.repo, Op.StartPayment(Payments.DEPOSIT, provider, env, pay.newOrder(), bk.id, null, bk.clientName, bk.phone,
            "Depósito reserva ${bk.code}", bk.deposit, usd = usd))
        return b.repo.db.paymentQueries.byId(pid).executeAsOne()
    }

    private suspend fun find(b: Biz, code: String, secret: String): Booking {
        val bk = b.repo.bookingByCode(code)
        if (bk == null || !Secure.same(bk.secret, secret)) throw ApiError(HttpStatusCode.NotFound, "No encontramos esa reserva")
        return bk
    }

    suspend fun status(slug: String, code: String, secret: String): PubBooking {
        val b = biz(slug, taking = false)
        return view(b, find(b, code, secret))
    }

    suspend fun cancel(call: ApplicationCall, slug: String, code: String, secret: String): PubBooking {
        val b = biz(slug, taking = false)
        limit(call, changeLimit, "cambio:${b.id}")
        val bk = find(b, code, secret)
        b.repo.applyLocalOnce(Op.SetBookingStatus(bk.id, BookingStatus.CANCELLED, "Cliente", "Página de reservas"), "Página de reservas", "Página de reservas", MAIN_BRANCH)
        return view(b, b.repo.bookingById(bk.id)!!)
    }

    suspend fun move(call: ApplicationCall, slug: String, code: String, secret: String, startAt: Long): PubBooking {
        val b = biz(slug, taking = false)
        limit(call, changeLimit, "cambio:${b.id}")
        val bk = find(b, code, secret)
        // Se cambia con las reglas de la página de su módulo (que tiene que estar recibiendo), venga del enlace que venga.
        val ctl = s.control.business(b.id)
        val state = PlanState.valueOf(s.entitlements(b.id).state)
        if (ctl == null || ctl.suspended || state == PlanState.SUSPENDED || state == PlanState.READ_ONLY || !kindTaking(b.settings, s.entitlements(b.id), bk.kind))
            throw ApiError(HttpStatusCode.Gone, "Este negocio no está recibiendo reservas por internet ahora")
        b.repo.applyLocalOnce(Op.MoveBooking(bk.id, startAt, true, "Página de reservas"), "Página de reservas", "Página de reservas", MAIN_BRANCH)
        return view(b, b.repo.bookingById(bk.id)!!)
    }

    suspend fun qr(slug: String, code: String, secret: String): String {
        val b = biz(slug, taking = false)
        val bk = find(b, code, secret)
        return qrSvg(bk.code)
    }

    private fun view(b: Biz, bk: Booking): PubBooking {
        val st = b.settings
        val items = WashItems.parse(bk.items)
        val live = bk.washTicketId?.let { tid ->
            val t = b.repo.db.washQueries.byId(tid).executeAsOneOrNull() ?: return@let null
            val ahead = if (t.status == WashStatus.QUEUE)
                b.repo.db.washQueries.board(t.day, t.branchId).executeAsList().count { it.status == WashStatus.QUEUE && it.createdAt < t.createdAt } else 0
            PubLive(Washes.turn(t.number), WashStatus.label(t.status), ahead, t.status == WashStatus.READY)
        }
        val whenText = "${Time.dayName(bk.startAt)} · ${Time.time(bk.startAt)}"
        val pays = if (bk.deposit > 0) b.repo.db.paymentQueries.byBooking(bk.id).executeAsList() else emptyList()
        val last = pays.lastOrNull()
        val approved = pays.lastOrNull { it.status in setOf(Payments.APPROVED, Payments.TO_REFUND, Payments.REFUNDED) && it.kind == Payments.DEPOSIT }
        val c = b.confOf(bk.kind)
        val sw = Bookings.swatch(c.color, bk.kind)
        val limit = bk.startAt - c.cancelHours * 3_600_000L
        val refund = when {
            bk.status != BookingStatus.CANCELLED || approved == null -> ""
            approved.status == Payments.APPROVED -> "KEPT"
            else -> approved.status
        }
        return PubBooking(
            bk.code, bk.secret, bk.kind, bk.status, BookingStatus.label(bk.status), bk.startAt, whenText, bk.clientName, bk.plate,
            if (bk.kind == BookingKind.WASH) VehicleType.of(bk.vehicleType).label else "", items.map { it.name }, bk.total, bk.therapist, live,
            bk.status in BookingStatus.live && bk.startAt > Time.now(), b.nameOf(bk.kind), com.vitrinapos.data.whatsappNumber(st.phone, st.whatsappCountry) ?: "",
            st.currencySymbol, b.slugOf(bk.kind), items.map { PubLine(it.name, Math.round(it.price * it.qty)) },
            bk.deposit, bk.paid, (bk.total - bk.paid).coerceAtLeast(0),
            if (bk.status == BookingStatus.HOLD) (pays.filter { it.status == Payments.PENDING }.maxOfOrNull { it.createdAt } ?: bk.createdAt) + Payments.HOLD_MINUTES * 60_000 else 0,
            (approved ?: last)?.provider?.let { Payments.providerName(it) }.orEmpty(), (approved ?: last)?.provider == Payments.PRACTICE,
            if (bk.status == BookingStatus.HOLD && last?.status == Payments.DECLINED) last.message.ifBlank { "El banco no aprobó el pago" } else "",
            approved?.card.orEmpty(), refund,
            if (bk.deposit > 0) "${Time.time(limit)} del ${Time.dayName(limit).replaceFirstChar { it.lowercase() }}" else "",
            if (bk.deposit > 0) limit else 0,
            if (Payments.depositPaypal(st)) usdOf(b, bk.deposit) else 0, Payments.depositProvider(st) != null, approved?.usd ?: 0,
            sw.dark, sw.light,
        )
    }

    // ---------- Pago del depósito ----------

    /** Página que lleva al cliente al banco (o a la página de práctica). Devuelve el HTML. */
    suspend fun payPage(call: ApplicationCall, slug: String, code: String, secret: String, method: String = ""): String {
        val b = biz(slug, taking = false)
        limit(call, changeLimit, "pago:${b.id}")
        val bk = find(b, code, secret)
        if (bk.status != BookingStatus.HOLD) return PayHtml.back(bookingLink(call, b, bk), "Esta reserva ya no espera pago.")
        val paypal = method == "paypal"
        val provider = (if (paypal) paypalProvider(b)?.takeIf { Payments.depositPaypal(b.settings) } else Payments.depositProvider(b.settings))
            ?: return PayHtml.back(bookingLink(call, b, bk), "El negocio ya no cobra depósitos en línea${if (paypal) " con PayPal" else " con tarjeta"}. Escríbele por WhatsApp.")
        val tries = b.repo.db.paymentQueries.byBooking(bk.id).executeAsList()
        if (tries.size >= 6) return PayHtml.back(bookingLink(call, b, bk), "Hiciste muchos intentos. Escríbele al negocio por WhatsApp.")
        // Un intento anterior sigue abierto (no se da por rechazado sin que el banco lo diga): si el banco lo aprueba, se anota;
        // si los dos se aprueban, el segundo queda por devolver. Al vencer, el barrido le pregunta al banco antes de cerrarlo.
        val p = startDeposit(b, bk, provider, if (paypal) usdOf(b, bk.deposit) else 0)
        return bankPage(call, b, p, "${origin(call)}/v1/pago/${b.slugOf(bk.kind)}/${p.orderNumber}")
    }

    /** La página que lleva al banco (o a la práctica) para el cobro [p]; [back] es la dirección de vuelta (sin el resultado). */
    private fun bankPage(call: ApplicationCall, b: Biz, p: Payment, back: String): String {
        return when (p.provider) {
            Payments.PRACTICE -> PayHtml.practice(b.name, p, b.settings.currencySymbol, "$back/practica")
            Payments.PAYPAL -> {
                val k = pay.paypalKeysOf(b.repo) ?: throw ApiError(HttpStatusCode.Gone, "El negocio no tiene PayPal listo")
                val (orderId, approve) = pay.paypalCreate(k, p.orderNumber, p.usd, "${p.concept} · ${b.name}", "$back/vuelta", "$back/cancelado", b.name)
                b.repo.metaPut("paysk.${p.id}", orderId)
                "REDIRECT:$approve"
            }
            Payments.AZUL -> {
                val c = pay.creds(b.repo, p.provider) ?: throw ApiError(HttpStatusCode.Gone, "El negocio no tiene el cobro en línea listo")
                PayHtml.redirect("Azul", PayEngine.azulPage(c.env), PayEngine.azulForm(c, p.orderNumber, p.amount, "$back/aprobado", "$back/rechazado", "$back/cancelado"))
            }
            else -> {
                val c = pay.creds(b.repo, p.provider) ?: throw ApiError(HttpStatusCode.Gone, "El negocio no tiene el cobro en línea listo")
                val (session, sk) = pay.cardnetSession(c, p.orderNumber, p.amount, "$back/vuelta", "$back/cancelado", call.ip())
                b.repo.metaPut("paysk.${p.id}", "$session|$sk")
                PayHtml.redirect("CardNET", PayEngine.cardnetBase(c.env) + "/authorize", linkedMapOf("SESSION" to session))
            }
        }
    }

    /** El banco devuelve al cliente: se revisa la respuesta, se anota y se le lleva a su reserva. Devuelve a dónde ir. */
    suspend fun payReturn(call: ApplicationCall, slug: String, order: String, result: String, params: Map<String, String>): String {
        // Membresía que se cobra sola: la vuelta trae "m.<código del enlace para guardar la tarjeta>".
        if (slug.startsWith("m.")) return s.memberAuto.payReturn(slug.removePrefix("m."), order, result, params)
        // Vitrina Pedidos (fase 3): "Tarjeta ahora" de un pedido de la app trae "t.<clave del pedido>".
        if (slug.startsWith("t.")) return s.tienda.pagos.payReturn(slug.removePrefix("t."), order) { repo, st, p -> settle(repo, st, p, result, params) }
        // Enlace de pago: la vuelta trae "e.<código del enlace>" en vez del enlace de reservas.
        if (slug.startsWith("e.")) {
            val code = slug.removePrefix("e.")
            val (b, l) = linkBiz(code)
            val p = b.repo.db.paymentQueries.byOrder(order).executeAsOneOrNull()?.takeIf { it.linkId == l.id }
                ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pago")
            val o = settle(b, p, result, params)
            return linkPath(call, code) + "?pago=" + (if (o?.status == Payments.APPROVED) "ok" else "no")
        }
        val b = biz(slug, taking = false)
        val p = b.repo.db.paymentQueries.byOrder(order).executeAsOneOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese pago")
        val bk = p.bookingId?.let { b.repo.bookingById(it) } ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos esa reserva")
        val outcome = settle(b, p, result, params)
        return bookingLink(call, b, bk) + "&pago=" + (if (outcome?.status == Payments.APPROVED) "ok" else "no")
    }

    /**
     * Revisa lo que dijo el banco (firma de Azul, consulta a CardNET o a PayPal, o la práctica) y lo anota.
     * Solo se anota lo comprobado: volver por "cancelar" o una respuesta sin firma no rechaza el cobro (sigue abierto hasta que venza).
     */
    private fun settle(b: Biz, p: Payment, result: String, params: Map<String, String>): PayOutcome? = settle(b.repo, b.settings, p, result, params)

    /** Lo mismo, con la base y la configuración del negocio (lo usa también el pago de las membresías que se cobran solas). */
    internal fun settle(repo: Repository, settings: AppSettings, p: Payment, result: String, params: Map<String, String>): PayOutcome? {
        val outcome: PayOutcome? = when {
            result == "cancelado" && p.provider == Payments.PRACTICE -> PayOutcome(Payments.DECLINED, message = "Cancelaste el pago")
            // Volvió por "cancelar": se le pregunta al banco por si igual se cobró; si no, el cobro sigue abierto.
            result == "cancelado" -> pay.gatewayStatus(repo, p)?.takeIf { it.status == Payments.APPROVED }
            p.provider == Payments.PRACTICE -> {
                if (!settings.payPractice) PayOutcome(Payments.DECLINED, message = "La práctica está apagada")
                else if (params["r"] == "ok") PayOutcome(Payments.APPROVED, "PR" + Secure.digits(4), if (p.usd > 0) "PayPal (práctica)" else "Visa ••1111", "PRACTICA")
                else PayOutcome(Payments.DECLINED, card = "Visa ••0002", message = "Fondos insuficientes (práctica)")
            }
            p.provider == Payments.AZUL -> pay.creds(repo, Payments.AZUL)?.let { PayEngine.azulCheck(it, params, p.orderNumber, p.amount) }
            p.provider == Payments.PAYPAL -> {
                val orderId = repo.metaGet("paysk.${p.id}").orEmpty()
                val k = pay.paypalKeysOf(repo)
                if (k == null || orderId.isBlank()) null
                else if (params["token"]?.let { it != orderId } == true) null
                else pay.paypalCapture(k, orderId, p.usd)
            }
            else -> {
                val c = pay.creds(repo, Payments.CARDNET)
                val (session, sk) = repo.metaGet("paysk.${p.id}").orEmpty().split('|').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
                if (c == null || session.isBlank()) null else pay.cardnetResult(c, session, sk)
            }
        }
        // Vencido o sin terminar: lo cierra el barrido (que respeta otro intento abierto de la misma reserva).
        val known = outcome?.takeIf { it.verified && (it.status == Payments.APPROVED || it.status == Payments.DECLINED) }
        if (known != null) {
            pay.record(repo, p, known)
            if (p.provider == Payments.CARDNET || p.provider == Payments.PAYPAL) repo.metaPut("paysk.${p.id}", "")
        }
        return known
    }

    // ---------- Enlaces de pago ----------

    /** El negocio de un enlace (su código empieza con el número del negocio) y el enlace. */
    private fun linkBiz(code: String): Pair<Biz, PayLink> {
        val clean = code.trim().uppercase()
        val id = clean.substringBefore('-', "").toLongOrNull(36) ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace de pago no existe")
        val b = s.control.business(id)?.takeIf { s.tenants.exists(id) } ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace de pago no existe")
        val repo = s.tenants.repo(id)
        pay.sweepLocal(repo)
        val st = repo.currentSettings()
        val l = repo.db.payLinkQueries.byCode(clean).executeAsOneOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "Este enlace de pago no existe")
        return Biz(id, st.businessName.ifBlank { b.name }, repo, st, null) to l
    }

    private fun linkPath(call: ApplicationCall, code: String) = if (call.request.host().startsWith("reservas.")) "/p/$code" else "/reservas/p/$code"

    /** Código nuevo para un enlace: el número del negocio y 8 letras al azar (difícil de adivinar). */
    fun newLinkCode(businessId: Long): String {
        val abc = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        return businessId.toString(36).uppercase() + "-" + (1..8).map { abc[java.security.SecureRandom().nextInt(abc.length)] }.joinToString("")
    }

    /** Datos de la página del enlace. Cada vez que el cliente lo abre queda anotado. */
    fun link(call: ApplicationCall, code: String): PubLink {
        limit(call, pageLimit, "enlace")
        val (b, l) = linkBiz(code)
        val now = Time.now()
        if (l.status == Payments.LINK_OPEN && l.expiresAt > now) b.repo.applyLocal(Op.PayLinkOpened(l.id), "Enlace de pago", "Enlace de pago", MAIN_BRANCH)
        return linkView(b, l, now)
    }

    private fun linkView(b: Biz, l: PayLink, now: Long): PubLink {
        val st = b.settings
        val tries = b.repo.db.paymentQueries.byLink(l.id).executeAsList()
        val paid = l.paymentId?.let { id -> tries.firstOrNull { it.id == id } }
        val state = Payments.linkState(l.status, l.expiresAt, now)
        val left = if (state == Payments.LINK_PAID && l.target == Payments.TO_RECEIVABLE && l.clientId != null)
            b.repo.db.saleQueries.openByClient(l.clientId).executeAsList().sumOf { it.balance } else null
        val lines = l.detail.lines().mapNotNull { r -> r.split('|').takeIf { it.size >= 2 }?.let { PubLine(it[0], it[1].toLongOrNull() ?: 0) } }
        return PubLink(
            l.code, b.name, com.vitrinapos.data.whatsappNumber(st.phone, st.whatsappCountry) ?: "", st.currencySymbol, l.concept, lines,
            l.clientName, l.amount, "${Time.dayName(l.expiresAt)}", state, Payments.providerName(l.provider), l.provider == Payments.PRACTICE,
            paid?.card.orEmpty(), paid?.authCode.orEmpty(), paid?.let { "${Time.dayName(it.updatedAt)} · ${Time.time(it.updatedAt)}" }.orEmpty(), left,
            if (state == Payments.LINK_OPEN && tries.lastOrNull()?.status == Payments.DECLINED) tries.last().message.ifBlank { "El banco no aprobó el pago" } else "",
            if (Payments.linkPaypal(st)) usdOf(b, l.amount) else 0, l.provider in Payments.cardProviders && Payments.ready(st, l.provider), paid?.usd ?: 0,
        )
    }

    /** Página que lleva al banco para pagar el enlace. */
    fun linkPayPage(call: ApplicationCall, code: String, method: String = ""): String {
        limit(call, changeLimit, "pago-enlace")
        val (b, l) = linkBiz(code)
        val now = Time.now()
        val back = linkPath(call, l.code)
        if (Payments.linkState(l.status, l.expiresAt, now) != Payments.LINK_OPEN) return PayHtml.back(back, "Este enlace ya no está activo.")
        val ent = s.entitlements(b.id)
        if (PlanState.valueOf(ent.state) == PlanState.SUSPENDED || s.control.business(b.id)?.suspended == true)
            return PayHtml.back(back, "Este negocio no está recibiendo pagos en línea ahora.")
        val paypal = method == "paypal"
        val provider = (if (paypal) paypalProvider(b)?.takeIf { Payments.linkPaypal(b.settings) } else l.provider.takeIf { it in Payments.cardProviders && Payments.ready(b.settings, it) })
            ?: return PayHtml.back(back, "El negocio ya no cobra ese enlace${if (paypal) " con PayPal" else " con tarjeta"}. Escríbele por WhatsApp.")
        val tries = b.repo.db.paymentQueries.byLink(l.id).executeAsList()
        if (tries.size >= 10) return PayHtml.back(back, "Hiciste muchos intentos. Escríbele al negocio por WhatsApp.")
        // Los intentos anteriores siguen abiertos: si el banco aprueba uno, se anota (y un pago repetido queda por devolver).
        val env = if (provider == Payments.PRACTICE) Payments.PRACTICE else pay.creds(b.repo, provider)?.env
            ?: return PayHtml.back(back, "El negocio no tiene el cobro en línea listo. Escríbele por WhatsApp.")
        val pid = pay.start(b.id, b.repo, Op.StartPayment(Payments.LINK, provider, env, pay.newOrder(), null, null, l.clientName, l.phone,
            l.concept.ifBlank { "Enlace de pago" }, l.amount, l.id, usd = if (paypal) usdOf(b, l.amount) else 0))
        val p = b.repo.db.paymentQueries.byId(pid).executeAsOne()
        return bankPage(call, b, p, "${origin(call)}/v1/pago/e.${l.code}/${p.orderNumber}")
    }

    private fun origin(call: ApplicationCall): String {
        val host = call.request.host()
        val local = host == "localhost" || host.startsWith("127.") || host == "0.0.0.0"
        val port = call.request.local.serverPort.takeIf { local && it != 80 && it != 443 }
        return (if (local) "http://" else "https://") + host + (port?.let { ":$it" } ?: "")
    }

    private fun bookingLink(call: ApplicationCall, b: Biz, bk: Booking): String {
        val slug = b.slugOf(bk.kind)
        val path = if (call.request.host().startsWith("reservas.")) "/$slug" else "/reservas/$slug"
        return "$path/r/${bk.code}?k=${bk.secret}"
    }

    // ---------- Pantalla de turnos (TV) y seguimiento del ticket ----------

    /**
     * El lavadero del enlace, si su plan lo incluye y no está suspendido (para la TV y el ticket no hace falta tener reservas).
     * Sirve cualquier enlace del negocio: el de la página del lavadero (el que da la app ahora) y el del negocio
     * de antes (QR de tickets y carnets ya impresos, la TV ya puesta); con los dos sale lo mismo, con el nombre del lavadero.
     */
    private fun washBiz(slug: String): Biz {
        val b = biz(slug, taking = false)
        val ent = s.entitlements(b.id)
        val state = PlanState.valueOf(ent.state)
        if (state == PlanState.SUSPENDED || state == PlanState.READ_ONLY || Modules.CARWASH !in ent.modules || !b.settings.modCarwash)
            throw ApiError(HttpStatusCode.Gone, "Este lavadero no tiene la pantalla de turnos activa")
        return Biz(b.id, b.nameOf(BookingKind.WASH), b.repo, b.settings, BookingKind.WASH, b.business)
    }

    private fun board(b: Biz, now: Long) = b.repo.db.washQueries.board(Washes.day(now), MAIN_BRANCH).executeAsList()

    fun screen(slug: String, key: String): PubScreen {
        val b = washBiz(slug)
        // La pantalla de turnos en la TV viene en el plan Lavadero y en Lavadero Pro (el ticket del cliente, en todos).
        if (Modules.TV !in s.entitlements(b.id).modules) throw ApiError(HttpStatusCode.Gone, "La pantalla de turnos no está incluida en el plan de este lavadero")
        val st = b.settings
        if (st.washScreenKey.isBlank() || !Secure.same(st.washScreenKey, key)) throw ApiError(HttpStatusCode.NotFound, "Este enlace de pantalla no es válido. Pide el nuevo en el programa.")
        val now = Time.now()
        val all = board(b, now).filter { it.status in WashStatus.open }.sortedBy { it.createdAt }
        val (waits, _) = Washes.waits(all.map { Triple(it.status, it.minutes, it.startedAt) }, st.washBays, now)
        val queue = all.filter { it.status == WashStatus.QUEUE }
        return PubScreen(
            b.name, Time.time(now),
            all.filter { it.status == WashStatus.WASHING || it.status == WashStatus.DETAIL }.map { t ->
                val left = Washes.remaining(t.minutes, t.startedAt, now)
                val where = listOfNotNull(t.bay.takeIf { it > 0 }?.let { "Bahía $it" }, if (t.status == WashStatus.DETAIL) "detalles" else null).joinToString(" · ")
                PubTurn(Washes.turn(t.number), Washes.maskPlate(t.plate), listOf(where, if (t.minutes > 0) (if (left > 0) "faltan $left min" else "casi listo") else "").filter { it.isNotBlank() }.joinToString(" · "))
            },
            queue.mapIndexed { i, t -> PubTurn(Washes.turn(t.number), Washes.maskPlate(t.plate), if ((waits.getOrNull(i) ?: 0) <= 0) "es el siguiente" else "~ ${waits[i]} min") },
            all.filter { it.status == WashStatus.READY }.sortedBy { it.readyAt ?: it.updatedAt }.map { t ->
                val ago = ((now - (t.readyAt ?: now)) / 60_000).toInt()
                PubTurn(Washes.turn(t.number), Washes.maskPlate(t.plate), if (ago <= 0) "¡Listo!" else "Listo hace $ago min", late = ago >= 30)
            },
        )
    }

    fun ticket(slug: String, code: String): PubTicket {
        val b = washBiz(slug)
        val st = b.settings
        val t = b.repo.db.washQueries.byCode(code.trim().uppercase()).executeAsOneOrNull() ?: throw ApiError(HttpStatusCode.NotFound, "No encontramos ese ticket")
        val now = Time.now()
        val open = board(b, now).filter { it.status in WashStatus.open }.sortedBy { it.createdAt }
        val (waits, _) = Washes.waits(open.map { Triple(it.status, it.minutes, it.startedAt) }, st.washBays, now)
        val queue = open.filter { it.status == WashStatus.QUEUE }
        val qi = queue.indexOfFirst { it.id == t.id }
        val step = when (t.status) { WashStatus.QUEUE -> 0; WashStatus.WASHING -> 1; WashStatus.DETAIL -> 2; WashStatus.READY -> 3; else -> 4 }
        return PubTicket(
            Washes.turn(t.number), Washes.maskPlate(t.plate), VehicleType.of(t.vehicleType).label, WashStatus.label(t.status), step,
            if (qi >= 0) qi else 0, if (qi >= 0) waits.getOrElse(qi) { 0 } else 0,
            if (t.status == WashStatus.WASHING || t.status == WashStatus.DETAIL) Washes.remaining(t.minutes, t.startedAt, now) else 0,
            t.status == WashStatus.READY, t.status == WashStatus.DELIVERED, t.status == WashStatus.CANCELLED, b.name,
            com.vitrinapos.data.whatsappNumber(st.phone, st.whatsappCountry) ?: "",
        )
    }

    /** Carnet del socio: solo con su clave. */
    fun memberCard(slug: String, code: String, key: String): PubCard = memberCard(washBiz(slug), code, key)

    private fun memberCard(b: Biz, code: String, key: String): PubCard {
        val m = b.repo.db.washMemberQueries.byCode(code.trim().uppercase()).executeAsOneOrNull()
        if (m == null || m.secret.isBlank() || !Secure.same(m.secret, key)) throw ApiError(HttpStatusCode.NotFound, "No encontramos ese carnet")
        val now = Time.now()
        return PubCard(
            m.code, b.name, m.planName, m.clientName, com.vitrinapos.data.WashMembers.platesOf(m), m.monthly == 1L, m.washes.toInt(), m.used.toInt(),
            m.paidUntil, Time.date(m.paidUntil), com.vitrinapos.data.WashMembers.state(m, now),
            com.vitrinapos.data.whatsappNumber(b.settings.phone, b.settings.whatsappCountry) ?: "",
        )
    }

    /**
     * QR del carnet: su propio enlace (con la cámara del celular abre el carnet; en la caja, el lector toma el código).
     * Lleva el enlace de la página del lavadero, aunque el carnet se haya abierto con el enlace de antes del negocio.
     */
    fun memberQr(slug: String, code: String, key: String, base: String): String {
        val b = washBiz(slug)
        val c = memberCard(b, code, key)
        return qrSvg("$base/${Bookings.washSlug(b.settings)}/s/${c.code}?k=$key")
    }

    // ---------- Dirección pública ----------

    @Volatile private var baseChecked = 0L
    @Volatile private var baseOk = false

    /**
     * La dirección de las reservas que muestra la app: el dominio propio (reservas.…) si ya apunta a algún lado,
     * o la que siempre funciona (api…/reservas). Se revisa cada 10 minutos.
     */
    fun baseUrl(requestHost: String): String {
        val fallback = "https://$requestHost/reservas"
        val url = s.config.bookingUrl.ifBlank { return fallback }
        val now = System.currentTimeMillis()
        if (now - baseChecked > 600_000) {
            baseChecked = now
            baseOk = runCatching { java.net.InetAddress.getByName(java.net.URI(url).host) }.isSuccess
        }
        return if (baseOk) url else fallback
    }

    // ---------- Página ----------

    fun page(): String = javaClass.getResource("/reservas/index.html")?.readText() ?: "<h1>Reservas</h1>"
    fun file(name: String): Pair<String, ContentType>? = when (name) {
        "app.js" -> javaClass.getResource("/reservas/app.js")?.readText()?.let { it to ContentType.Application.JavaScript }
        "app.css" -> javaClass.getResource("/reservas/app.css")?.readText()?.let { it to ContentType.Text.CSS }
        "pago.js" -> javaClass.getResource("/reservas/pago.js")?.readText()?.let { it to ContentType.Application.JavaScript }
        "extras.js" -> javaClass.getResource("/reservas/extras.js")?.readText()?.let { it to ContentType.Application.JavaScript }
        else -> null
    }

    companion object {
        /** Los ajustes que cambian los enlaces de las páginas (al guardarlos se anotan en la nube). */
        val SLUG_KEYS = setOf("bookingSlug", "bookingWash", "bookingSpa", "modCarwash", "modSpa", "businessType")

        /** Código QR como imagen SVG (nítido en cualquier tamaño). */
        fun qrSvg(text: String): String {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
            val n = m.width
            val sb = StringBuilder("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="-2 -2 ${n + 4} ${n + 4}" shape-rendering="crispEdges"><rect x="-2" y="-2" width="${n + 4}" height="${n + 4}" fill="#fff"/><path fill="#111" d="""")
            for (y in 0 until n) for (x in 0 until n) if (m.get(x, y)) sb.append("M$x ${y}h1v1h-1z")
            return sb.append("\"/></svg>").toString()
        }
    }
}

/** ¿La página se pidió por el dominio de reservas (reservas.facturaprord.online)? */
private fun ApplicationCall.onBookingHost() = request.host().startsWith("reservas.")

private suspend fun ApplicationCall.securePage(text: String, type: ContentType) {
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "no-referrer")
    response.headers.append("Cache-Control", if (type == ContentType.Text.Html) "no-store" else "public, max-age=600")
    respondText(text, type)
}

fun Route.reservasRoutes(s: VitrinaServer, r: Reservas) {
    // Archivos de la página (en los dos dominios).
    get("/reservas-app/{archivo}") {
        val (text, type) = r.file(call.parameters["archivo"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.securePage(text, type)
    }
    // La página: api.…/reservas/<enlace> siempre; y reservas.…/<enlace> en su propio dominio.
    get("/reservas/{slug}") { call.securePage(r.page(), ContentType.Text.Html) }
    get("/reservas/{slug}/r/{code}") { call.securePage(r.page(), ContentType.Text.Html) }
    // Pantalla de turnos (TV) y seguimiento del ticket: la misma página, en otro modo.
    get("/reservas/{slug}/pantalla") { call.securePage(r.page(), ContentType.Text.Html) }
    get("/reservas/{slug}/t/{code}") { call.securePage(r.page(), ContentType.Text.Html) }
    get("/reservas/{slug}/s/{code}") { call.securePage(r.page(), ContentType.Text.Html) }
    // Membresía que se cobra sola: el enlace para guardar la tarjeta (api.…/reservas/m/<código> y reservas.…/m/<código>).
    suspend fun ApplicationCall.memberCardPage() {
        response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
        response.headers.append("X-Content-Type-Options", "nosniff")
        response.headers.append("Referrer-Policy", "no-referrer")
        response.headers.append("Cache-Control", "no-store")
        respondText(s.memberAuto.page(parameters["code"].orEmpty(), ip()), ContentType.Text.Html)
    }
    get("/reservas/m/{code}") { call.memberCardPage() }
    get("/m/{code}") {
        if (!call.onBookingHost()) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.memberCardPage()
    }
    // Enlace de pago: api.…/reservas/p/<código> y reservas.…/p/<código>.
    get("/reservas/p/{code}") { call.securePage(r.page(), ContentType.Text.Html) }
    get("/p/{code}") {
        if (!call.onBookingHost()) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.securePage(r.page(), ContentType.Text.Html)
    }
    get("/{slug}/s/{code}") {
        if (!call.onBookingHost()) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.securePage(r.page(), ContentType.Text.Html)
    }
    get("/{slug}/pantalla") {
        if (!call.onBookingHost()) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.securePage(r.page(), ContentType.Text.Html)
    }
    get("/{slug}/t/{code}") {
        if (!call.onBookingHost()) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.securePage(r.page(), ContentType.Text.Html)
    }
    get("/{slug}") {
        if (!call.onBookingHost()) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.securePage(r.page(), ContentType.Text.Html)
    }
    get("/{slug}/r/{code}") {
        if (!call.onBookingHost()) return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.securePage(r.page(), ContentType.Text.Html)
    }
    get("/") {
        // El dominio propio de la página web muestra la página de Vitrina POS.
        if (!call.onBookingHost()) { if (!call.sitioRoot()) call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe")); return@get }
        call.securePage("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>Reservas</title>" +
            "<body style='font-family:system-ui;padding:40px;text-align:center'><h2>Reservas en línea</h2><p>Abre el enlace que te dio el negocio.</p>", ContentType.Text.Html)
    }
}

/** Lo que pide la página (dentro de /v1). */
fun Route.reservasApi(s: VitrinaServer, r: Reservas) {
    val limit = RateLimiter(120)
    suspend fun ApplicationCall.guard() {
        if (!limit.allow("pagina:" + ip())) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un momento.")
    }
    get("/reservas/{slug}/datos") { call.guard(); call.respond(r.info(call.parameters["slug"]!!)) }
    get("/reservas/{slug}/horas") {
        call.guard()
        val q = call.request.queryParameters
        call.respond(r.slots(call.parameters["slug"]!!, q["tipo"].orEmpty(), q["dia"].orEmpty(),
            q["servicios"].orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }, q["con"].orEmpty(), ReservasExtras.ids(q["extras"])))
    }
    post("/reservas/{slug}") { call.guard(); call.respond(r.create(call, call.parameters["slug"]!!, call.receive<PubBookingReq>())) }
    get("/reservas/{slug}/r/{code}") {
        call.guard()
        call.respond(r.status(call.parameters["slug"]!!, call.parameters["code"]!!, call.request.queryParameters["k"].orEmpty()))
    }
    get("/reservas/{slug}/r/{code}/qr.svg") {
        call.guard()
        val svg = r.qr(call.parameters["slug"]!!, call.parameters["code"]!!, call.request.queryParameters["k"].orEmpty())
        call.response.headers.append("Cache-Control", "private, max-age=3600")
        call.respondText(svg, ContentType.Image.SVG)
    }
    get("/reservas/{slug}/pantalla") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(r.screen(call.parameters["slug"]!!, call.request.queryParameters["k"].orEmpty()))
    }
    get("/reservas/{slug}/t/{code}") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(r.ticket(call.parameters["slug"]!!, call.parameters["code"]!!))
    }
    get("/reservas/{slug}/s/{code}") {
        call.guard()
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(r.memberCard(call.parameters["slug"]!!, call.parameters["code"]!!, call.request.queryParameters["k"].orEmpty()))
    }
    get("/reservas/{slug}/s/{code}/qr.svg") {
        call.guard()
        val svg = r.memberQr(call.parameters["slug"]!!, call.parameters["code"]!!, call.request.queryParameters["k"].orEmpty(), r.baseUrl(call.request.host()))
        call.response.headers.append("Cache-Control", "private, max-age=3600")
        call.respondText(svg, ContentType.Image.SVG)
    }
    post("/reservas/{slug}/r/{code}/cancelar") {
        call.guard()
        call.respond(r.cancel(call, call.parameters["slug"]!!, call.parameters["code"]!!, call.request.queryParameters["k"].orEmpty()))
    }
    post("/reservas/{slug}/r/{code}/cambiar") {
        call.guard()
        call.respond(r.move(call, call.parameters["slug"]!!, call.parameters["code"]!!, call.request.queryParameters["k"].orEmpty(), call.receive<PubMove>().startAt))
    }
    // Para la app: la dirección pública de las reservas (el dominio propio si está configurado).
    // ---------- Depósito: ir al banco y volver ----------
    get("/reservas/{slug}/r/{code}/pagar") {
        call.guard()
        val html = r.payPage(call, call.parameters["slug"]!!, call.parameters["code"]!!, call.request.queryParameters["k"].orEmpty(), call.request.queryParameters["m"].orEmpty())
        if (html.startsWith("REDIRECT:")) { call.response.headers.append("Cache-Control", "no-store"); return@get call.respondRedirect(html.removePrefix("REDIRECT:"), permanent = false) }
        call.response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self' ${PayEngine.FORM_HOSTS}")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.response.headers.append("Referrer-Policy", "no-referrer")
        call.response.headers.append("Cache-Control", "no-store")
        call.respondText(html, ContentType.Text.Html)
    }
    suspend fun ApplicationCall.payBack() {
        val params = HashMap<String, String>()
        request.queryParameters.entries().forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
        if (request.httpMethod == HttpMethod.Post) runCatching { receiveParameters() }.getOrNull()?.entries()?.forEach { (k, v) -> v.firstOrNull()?.let { params[k] = it.take(300) } }
        val to = r.payReturn(this, parameters["slug"]!!, parameters["order"]!!, parameters["res"]!!, params)
        response.headers.append("Cache-Control", "no-store")
        respondRedirect(to, permanent = false)
    }
    get("/pago/{slug}/{order}/{res}") { call.guard(); call.payBack() }
    // Enlace de pago: los datos y el paso al banco.
    get("/enlace/{code}") { call.guard(); call.respond(r.link(call, call.parameters["code"]!!)) }
    get("/enlace/{code}/pagar") {
        call.guard()
        val html = r.linkPayPage(call, call.parameters["code"]!!, call.request.queryParameters["m"].orEmpty())
        if (html.startsWith("REDIRECT:")) { call.response.headers.append("Cache-Control", "no-store"); return@get call.respondRedirect(html.removePrefix("REDIRECT:"), permanent = false) }
        call.response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self' ${PayEngine.FORM_HOSTS}")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.response.headers.append("Referrer-Policy", "no-referrer")
        call.response.headers.append("Cache-Control", "no-store")
        call.respondText(html, ContentType.Text.Html)
    }
    post("/pago/{slug}/{order}/{res}") { call.guard(); call.payBack() }
    get("/reservas-base") { call.respond(mapOf("url" to r.baseUrl(call.request.host()))) }
}
