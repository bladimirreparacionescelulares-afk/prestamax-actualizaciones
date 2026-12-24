package com.vitrinapos.server

import com.vitrinapos.data.DatePick
import com.vitrinapos.data.Debts
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.MAIN_BRANCH
import com.vitrinapos.data.Money
import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Repository
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Time
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.fiadoDailySync
import com.vitrinapos.data.fiadoStatementSync
import com.vitrinapos.data.fiadoRemindersDue
import com.vitrinapos.data.fiadoRowSync
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.Message
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import io.ktor.server.request.header
import io.ktor.server.request.host
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.utils.io.toByteArray
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File
import java.util.UUID

/**
 * Fiados de equipos (88) en la nube: la página del cliente (dirección/fiado/<negocio>.<firma>/<F-0012>.<firma>), "Pagar mi
 * cuota" con los enlaces de pago del negocio, "Pagué por transferencia" con la foto del comprobante (espera a que el negocio la
 * apruebe en la app), los recordatorios de cada día por correo y el recibo por correo al cobrar.
 *
 * La página solo muestra lo de ese fiado: el primer nombre del cliente, el equipo, sus cuotas y lo que falta. Nunca su
 * cédula, su teléfono, su correo, sus fotos ni el contrato. Un enlace con la firma mala contesta 404.
 */

@Serializable data class PubFiadoCuota(val n: Int, val due: String, val amount: Long, val left: Long, val status: String)

/** Una línea de "A pagar hoy": "Cuota 3 · 20 dic" y cuánto. */
@Serializable data class PubPayLine(val label: String, val amount: Long)

@Serializable data class PubFiado(
    val business: String, val logo: String, val code: String, val firstName: String, val device: String, val brand: String, val sym: String,
    val owed: Long, val fees: Long, val paidCount: Int, val count: Int, val pct: Int, val status: String, val chip: String,
    val nextText: String, val nextAmount: Long, val lateDays: Int, val cuotas: List<PubFiadoCuota>,
    /** "Pagar mi cuota" (con los enlaces de pago del negocio) y cuánto (las cuotas que vencen ya y el recargo de hasta hoy). */
    val canPay: Boolean, val payAmount: Long,
    /** "Pagué por transferencia" y a dónde transferir. */
    val transfer: Boolean, val transferInfo: String,
    /** Comprobantes que esperan a que el negocio los revise. */
    val pending: Long, val whatsapp: String, val version: String = "",
    /** "A pagar hoy" desglosado: las cuotas, el recargo por atraso (con sus días) y el total ([payAmount]). */
    val payLines: List<PubPayLine> = emptyList(), val payFee: Long = 0, val feeLabel: String = "",
    /** Mejoras (90): "Pagar todo hoy" con el descuento por saldar antes (si el negocio lo tiene encendido): lo que falta, el descuento y el total. */
    val canPayAll: Boolean = false, val allOwed: Long = 0, val allDiscount: Long = 0, val allTotal: Long = 0,
    /** El estado de cuenta se puede ver e imprimir (o guardar en PDF) desde la página. */
    val statement: Boolean = true,
)

/** Una línea del estado de cuenta en la página del cliente: la fecha, qué fue y el monto (las rebajas en negativo). */
@Serializable data class PubStatementLine(val date: String, val detail: String, val amount: Long)

@Serializable data class PubStatement(
    val business: String, val code: String, val clientName: String, val device: String, val date: String, val sym: String,
    val paid: Long, val owed: Long, val nextText: String, val lines: List<PubStatementLine>,
)

@Serializable data class PubFiadoPay(val url: String)
@Serializable data class PubFiadoPhoto(val photo: String)
@Serializable data class PubFiadoProofReq(val amount: Long, val photo: String, val note: String = "")

class FiadoCloud(private val s: VitrinaServer) {
    private val log = LoggerFactory.getLogger("fiados")

    /** La dirección pública de la nube (los enlaces de los correos, que no vienen de una página). */
    var publicUrl: String = System.getenv("VITRINA_PUBLIC_URL")?.takeIf { it.isNotBlank() } ?: com.vitrinapos.net.Cloud.DEFAULT_URL

    /** Enlaces que no valen, cada 10 minutos por dirección (al agotarse no consulta nada más: probar firmas no sirve). */
    private val badLimit = RateLimiter(20, 10 * 60_000L)
    /** Consultas de enlaces buenos cada 10 minutos por dirección. */
    private val viewLimit = RateLimiter(300, 10 * 60_000L)
    /** Pagar, subir la foto y enviar el comprobante: pocos por hora por dirección. */
    private val actionLimit = RateLimiter(12, 3_600_000L)

    private class Ctx(val biz: Long, val name: String, val repo: Repository, val st: com.vitrinapos.data.AppSettings, val f: com.vitrinapos.db.Fiado)

    private fun ctx(call: ApplicationCall, id: String, code: String, count: Boolean = true): Ctx {
        val ip = call.ip()
        val tooMany = ApiError(HttpStatusCode.TooManyRequests, "Demasiadas consultas. Espera unos minutos y vuelve a probar.")
        if (badLimit.full("fio:$ip")) throw tooMany
        fun bad(): Nothing { badLimit.allow("fio:$ip"); throw ApiError(HttpStatusCode.NotFound, "Este enlace no es válido. Pídele al negocio que te lo mande otra vez.") }
        val p = Fiados.parse(id, code) ?: bad()
        if (!s.tenants.exists(p.biz)) bad()
        val repo = s.tenants.repo(p.biz)
        val st = repo.currentSettings()
        if (!Fiados.valid(st.repairKey, p)) bad()
        if (count && !viewLimit.allow("fiov:$ip")) throw tooMany
        val ent = s.entitlements(p.biz)
        if (PlanState.valueOf(ent.state) == PlanState.SUSPENDED || s.control.business(p.biz)?.suspended == true)
            throw ApiError(HttpStatusCode.Gone, "Esta página no está disponible ahora. Pregunta directamente en el negocio.")
        val f = repo.db.fiadoQueries.byNumber(p.number).executeAsList().firstOrNull() ?: bad()
        return Ctx(p.biz, st.businessName.ifBlank { s.control.business(p.biz)?.name.orEmpty() }, repo, st, f)
    }

    fun view(call: ApplicationCall, id: String, code: String): PubFiado {
        val c = ctx(call, id, code)
        val r = c.repo.fiadoRowSync(c.f)
        val cfg = c.repo.fiadoConfNow().cfg
        val sym = c.st.currencySymbol
        val n = r.next
        val active = r.active && r.owed > 0
        // "A pagar hoy": las cuotas que vencen ya (o la próxima) y el recargo, con las mismas reglas de la app.
        val today = Fiados.payToday(r)
        val canPay = active && today.total > 0 && Payments.linksOn(c.st)
        val payAmount = if (!canPay) 0 else today.total
        val logo = c.st.logoPath?.let { c.repo.imageFile(it) }?.takeIf { it.isFile }?.let { "/v1/fiado/$id/$code/logo?t=${it.lastModified()}" }.orEmpty()
        val transferInfo = cfg.transferInfo.ifBlank { com.vitrinapos.data.Shop.config(c.st).transferInfo }
        val out = PubFiado(
            c.name, logo, r.code, r.firstName, c.f.device.take(60), Fiados.brandLabel(c.f.brand), sym, r.owed, r.feesDue, r.paidCount, r.cuotas.size, r.pct,
            c.f.status, r.chip.label,
            n?.let { "${if (it.status == Debts.Status.LATE) "Atrasada" else "Próxima"}: ${DatePick.dayShort(it.c.due)} · ${Money.whole(it.left, sym)}" }.orEmpty(),
            n?.left ?: 0, r.lateDays,
            r.states.map { st ->
                val label = when (st.status) { Debts.Status.PAID -> "Pagada"; Debts.Status.LATE -> "Atrasada"; Debts.Status.NEXT -> "Próxima"; else -> "Pendiente" }
                PubFiadoCuota(st.c.n, DatePick.dayShort(st.c.due), st.c.amount, st.left, label)
            },
            canPay, payAmount, active && cfg.transfer, if (active && cfg.transfer) transferInfo else "",
            r.pendingProofs.sumOf { it.amount }, com.vitrinapos.data.whatsappNumber(c.st.phone, c.st.whatsappCountry).orEmpty(),
            payLines = if (canPay) today.lines.map { PubPayLine(it.first, it.second) } else emptyList(),
            payFee = if (canPay) today.fee else 0, feeLabel = if (canPay && today.fee > 0) Fiados.feeLabel(today.feeDays) else "",
            canPayAll = canPay && cfg.earlyDiscount && r.balance > 0, allOwed = if (canPay) r.owed else 0,
            allDiscount = if (canPay && cfg.earlyDiscount) Fiados.earlyDiscount(r, cfg) else 0,
            allTotal = if (canPay && cfg.earlyDiscount) r.owed - Fiados.earlyDiscount(r, cfg) else 0,
        )
        return out.copy(version = Secure.sha256(kotlinx.serialization.json.Json.encodeToString(PubFiado.serializer(), out)).take(16))
    }

    /**
     * "Pagar mi cuota": crea un enlace de pago del negocio por lo de hoy (las cuotas que vencen ya o la próxima, más el recargo
     * por atraso calculado aquí con las reglas de la app) y devuelve su dirección.
     */
    fun pay(call: ApplicationCall, id: String, code: String, base: String, all: Boolean = false): PubFiadoPay {
        val c = ctx(call, id, code)
        if (!actionLimit.allow("fiop:${call.ip()}")) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un rato y vuelve a probar.")
        val r = c.repo.fiadoRowSync(c.f)
        if (!r.active || r.owed <= 0) throw ApiError(HttpStatusCode.Conflict, "Este fiado no tiene cuotas pendientes")
        val provider = Payments.linkProvider(c.st) ?: Payments.PAYPAL.takeIf { Payments.linkPaypal(c.st) }
            ?: throw ApiError(HttpStatusCode.Conflict, "Este negocio no cobra en línea. Paga en el negocio o por transferencia.")
        val link = newCode(c.biz)
        val (concept, lines, amount) = if (all) {
            // "Pagar todo hoy" (90): lo que falta, el recargo y el descuento por saldar antes (la misma cuenta de la tienda).
            val cfg = c.repo.fiadoConfNow().cfg
            if (!cfg.earlyDiscount) throw ApiError(HttpStatusCode.Conflict, "Este negocio no tiene \"Pagar todo hoy\" en línea")
            val disc = Fiados.earlyDiscount(r, cfg)
            Triple("Saldar el fiado ${r.code} · ${c.f.device}",
                listOfNotNull("Lo que falta" to r.balance, (Fiados.feeLabel(0) to r.feesDue).takeIf { r.feesDue > 0 }, (Fiados.DISCOUNT_REASON to -disc).takeIf { disc > 0 }),
                r.owed - disc)
        } else {
            val today = Fiados.payToday(r)
            Triple((if (today.fee > 0) "Cuota y recargo del fiado " else "Cuota del fiado ") + "${r.code} · ${c.f.device}",
                today.lines + listOfNotNull((Fiados.feeLabel(today.feeDays) to today.fee).takeIf { today.fee > 0 }), today.total)
        }
        if (amount <= 0) throw ApiError(HttpStatusCode.Conflict, "No hay cuota para pagar ahora")
        try {
            c.repo.applyLocal(Op.CreatePayLink(link, Payments.TO_FIADO, c.f.clientId, null, c.f.clientName, c.f.clientPhone, concept.take(120),
                // El desglose en la página del enlace ("texto|monto" por línea): las cuotas, el recargo y el descuento.
                lines.joinToString("\n") { "${it.first.replace('|', '/')}|${it.second}" },
                amount, 2, provider, "Página del cliente", fiadoId = c.f.id),
                "Página del cliente", "Página del cliente", MAIN_BRANCH)
        } catch (e: RuleException) { throw ApiError(HttpStatusCode.Conflict, e.message ?: "No se pudo") }
        return PubFiadoPay(base + "/p/" + link)
    }

    /** El estado de cuenta (90): lo pagado, lo que falta, la próxima y cada pago (con recargos y rebajas). */
    fun statement(call: ApplicationCall, id: String, code: String): PubStatement {
        val c = ctx(call, id, code)
        val r = c.repo.fiadoRowSync(c.f)
        val sym = c.st.currencySymbol
        val lines = c.repo.fiadoStatementSync(c.f)
        val n = r.next
        return PubStatement(c.name, r.code, r.firstName, c.f.device.take(60), Time.date(System.currentTimeMillis()), sym,
            r.credits.sumOf { it.amount }, r.owed, if (r.active && n != null) "${DatePick.dayShort(n.c.due)} · ${Money.whole(n.left, sym)}" else "",
            lines.map { PubStatementLine(DatePick.dayMonth(Time.local(it.at).date), it.detail, it.amount) })
    }

    /**
     * Un enlace de un fiado se pagó en línea (90): el recibo por correo y por WhatsApp, como al cobrar en la tienda. Si llegó
     * cuando ya no debía (queda por devolver) no hay recibo.
     */
    fun onlinePaid(repo: Repository, p: com.vitrinapos.db.Payment) {
        val l = p.linkId?.let { repo.db.payLinkQueries.byId(it).executeAsOneOrNull() }?.takeIf { it.target == Payments.TO_FIADO } ?: return
        val fid = l.fiadoId ?: return
        val pay = repo.db.fiadoQueries.paysOf(fid).executeAsList().lastOrNull { it.paymentId == p.id } ?: return
        val biz = s.tenants.idOf(repo) ?: return
        receipt(biz, repo, pay.id, "Pago en línea")
    }

    /** El código del enlace de pago: el número del negocio y 8 letras al azar (como los enlaces de Cobros en línea). */
    private fun newCode(biz: Long): String {
        val abc = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
        val rnd = java.security.SecureRandom()
        return biz.toString(36).uppercase() + "-" + (1..8).map { abc[rnd.nextInt(abc.length)] }.joinToString("")
    }

    /** La foto del comprobante de la transferencia (JPG, PNG o WebP de hasta 3 MB). */
    suspend fun upload(call: ApplicationCall, id: String, code: String): PubFiadoPhoto {
        val c = ctx(call, id, code)
        if (!c.repo.fiadoConfNow().cfg.transfer || c.f.status != Fiados.ACTIVE) throw ApiError(HttpStatusCode.Conflict, "Este fiado no recibe comprobantes")
        if (!actionLimit.allow("fiof:${call.ip()}")) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiadas fotos. Espera un rato y vuelve a probar.")
        val size = call.request.header("Content-Length")?.toLongOrNull() ?: throw ApiError(HttpStatusCode.LengthRequired, "Falta el tamaño de la foto")
        if (size > MAX_PHOTO) throw ApiError(HttpStatusCode.PayloadTooLarge, "La foto pesa demasiado (máximo 3 MB)")
        val bytes = call.receiveChannel().toByteArray()
        if (bytes.size > MAX_PHOTO || bytes.size < 100) throw ApiError(HttpStatusCode.BadRequest, "Esa foto no se pudo leer")
        val ext = when {
            bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() -> "png"
            String(bytes, 0, 4) == "RIFF" && String(bytes, 8, 4) == "WEBP" -> "webp"
            else -> throw ApiError(HttpStatusCode.UnsupportedMediaType, "Sube una foto (JPG, PNG o WebP) del comprobante")
        }
        val name = "fp_" + UUID.randomUUID().toString().replace("-", "").take(20) + "." + ext
        s.savePhoto(c.biz, c.repo.imagesDir.apply { mkdirs() }, name, bytes)
        return PubFiadoPhoto(name)
    }

    /** "Pagué por transferencia": queda esperando a que el negocio lo apruebe en la app. */
    fun proof(call: ApplicationCall, id: String, code: String, req: PubFiadoProofReq) {
        val c = ctx(call, id, code)
        if (!c.repo.fiadoConfNow().cfg.transfer) throw ApiError(HttpStatusCode.Conflict, "Este fiado no recibe comprobantes")
        if (!actionLimit.allow("fioc:${call.ip()}")) throw ApiError(HttpStatusCode.TooManyRequests, "Demasiados intentos. Espera un rato y vuelve a probar.")
        if (!PHOTO_NAME.matches(req.photo) || !File(c.repo.imagesDir, req.photo).isFile) throw ApiError(HttpStatusCode.BadRequest, "Vuelve a subir la foto del comprobante")
        try {
            c.repo.applyLocal(Op.SaveFiadoProof(c.f.id, req.amount, req.photo, req.note.take(200)), "Página del cliente", "Página del cliente", MAIN_BRANCH)
        } catch (e: RuleException) { throw ApiError(HttpStatusCode.UnprocessableEntity, e.message ?: "No se pudo") }
    }

    /** El logo del negocio (ninguna otra foto). */
    fun logo(call: ApplicationCall, id: String, code: String): File {
        val c = ctx(call, id, code, count = false)
        return c.st.logoPath?.let { c.repo.imageFile(it) }?.takeIf { it.isFile } ?: throw ApiError(HttpStatusCode.NotFound, "No existe")
    }

    fun page(): String = javaClass.getResource("/fiado/index.html")?.readText() ?: "<h1>Tu fiado</h1>"
    fun file(name: String): Pair<String, ContentType>? = when (name) {
        "fiado.js" -> javaClass.getResource("/fiado/fiado.js")?.readText()?.let { it to ContentType.Application.JavaScript }
        else -> null
    }

    // ---------- Recordatorios de cada día y el recibo por correo ----------

    /** La dirección de la página del cliente (con el dominio público del servidor). */
    fun link(biz: Long, st: com.vitrinapos.data.AppSettings, number: Long): String =
        if (!com.vitrinapos.data.RepairLink.usable(st.repairKey)) "" else Fiados.url(publicUrl, biz, st.repairKey, number)

    /** Los negocios que pueden recibir recordatorios: con el módulo en el plan, sin suspender ni en solo lectura. */
    private fun eligible(): List<Long> = s.control.allBusinesses().filter { b ->
        if (b.suspended || !s.tenants.exists(b.id)) return@filter false
        val ent = runCatching { s.entitlements(b.id) }.getOrNull() ?: return@filter false
        Modules.FIADOS in ent.modules && PlanState.valueOf(ent.state) !in setOf(PlanState.READ_ONLY, PlanState.SUSPENDED)
    }.map { it.id }

    /**
     * Los recordatorios de hoy en todos los negocios con el módulo, sin mirar la hora: 1 día antes, el día y cada N días de
     * atraso (lo que esté encendido), a los clientes con correo. Cada uno queda en el historial del fiado y no se repite el
     * mismo día. Lo de cada hora es [runHourly].
     */
    fun runAll(now: Long = System.currentTimeMillis()): Int {
        var sent = 0
        for (id in eligible()) runCatching { sent += s.tenants.use(id) { repo -> remindOne(id, repo, now) } }.onFailure { log.error("Falló los recordatorios de fiados del negocio {}", id, it) }
        if (sent > 0) log.info("Recordatorios de fiados enviados: {}", sent)
        return sent
    }

    /**
     * Cada hora: los recordatorios de los negocios a los que les llegó su hora ("Hora de los recordatorios", 9:00 a. m. de
     * entrada, hora de República Dominicana). Si el servidor estuvo apagado a esa hora, salen hasta [CATCH_UP] horas después.
     * Cada negocio una sola vez al día (queda anotado en la base central; además cada correo queda en su fiado y no se repite).
     */
    fun runHourly(now: Long = System.currentTimeMillis()): Int {
        val local = java.time.Instant.ofEpochMilli(now).atZone(Tenants.ZONE)
        val day = local.toLocalDate().toString()
        var sent = 0
        for (id in eligible()) {
            // El resumen del día para el dueño (90): a la misma hora, una vez al día.
            val sumKey = summaryKey(id)
            if (runCatching { s.control.setting(sumKey) }.getOrNull() != day) runCatching {
                s.tenants.use(id) { repo ->
                    if (!hourDue(repo.fiadoConfNow().cfg.remindHour, local.hour)) return@use
                    daily(id, repo, now)
                    s.control.setSetting(sumKey, day)
                }
            }.onFailure { log.error("Falló el resumen de fiados del negocio {}", id, it) }
            val key = doneKey(id)
            if (runCatching { s.control.setting(key) }.getOrNull() == day) continue
            runCatching {
                s.tenants.use(id) { repo ->
                    val hour = repo.fiadoConfNow().cfg.remindHour
                    if (!hourDue(hour, local.hour)) return@use
                    val (n, retry) = remind(id, repo, now)
                    sent += n
                    // Si Meta estaba ocupado (WhatsApp automático), se vuelve a probar la hora siguiente mientras quede tiempo.
                    if (!retry || !hourDue(hour, local.hour + 1)) s.control.setSetting(key, day)
                }
            }.onFailure { log.error("Falló los recordatorios de fiados del negocio {}", id, it) }
        }
        if (sent > 0) log.info("Recordatorios de fiados enviados: {}", sent)
        return sent
    }

    fun remindOne(biz: Long, repo: Repository, now: Long = System.currentTimeMillis()): Int = remind(biz, repo, now).first

    /**
     * Los recordatorios de hoy de un negocio: por WhatsApp automático (si está conectado, la plantilla aprobada y encendida, y
     * el cliente aceptó) y por correo (si tiene correo). Cada canal se anota en el fiado y no se repite el mismo día.
     * Devuelve cuántos salieron y si Meta pidió probar más tarde.
     */
    fun remind(biz: Long, repo: Repository, now: Long = System.currentTimeMillis()): Pair<Int, Boolean> {
        val st = repo.currentSettings()
        if (!repo.fiadoConfNow().on && repo.db.fiadoQueries.active().executeAsList().isEmpty()) return 0 to false
        val name = st.businessName.ifBlank { s.control.business(biz)?.name.orEmpty() }
        val today = Time.local(now).date
        val wa = repo.waConfNow().on
        var sent = 0
        var retry = false
        for ((r, kind) in repo.fiadoRemindersDue(today)) {
            val tag = Fiados.remindTag(kind)
            val link = link(biz, st, r.f.number)
            if (wa && !Fiados.remindedOn(r.f.events, today, tag, Fiados.EV_WHATSAPP)) {
                val res = runCatching { s.whatsapp.fiadoReminder(biz, repo, r, link, "Recordatorios", tag).first }.onFailure { log.warn("WhatsApp: falló el recordatorio de {}", r.code, it) }.getOrNull()
                when (res?.result) { WhatsAppCloud.Result.SENT -> sent++; WhatsAppCloud.Result.RETRY -> retry = true; else -> {} }
            }
            if (Fiados.remindedOn(r.f.events, today, tag)) continue
            val to = r.f.clientEmail.takeIf { it.contains('@') } ?: continue
            val text = Fiados.reminderText(kind, r, name, st.currencySymbol, link)
            if (!s.mailer.send(to, Fiados.reminderSubject(kind, name), text)) continue
            sent++
            repo.applyLocal(Op.LogFiado(r.f.id, Fiados.EV_EMAIL, "[$tag] " + Fiados.reminderSubject(kind, name).substringAfter(" · ")),
                "Recordatorios", "Nube", MAIN_BRANCH)
        }
        return sent to retry
    }

    /**
     * El recibo al cobrar: por correo (si está encendido y el cliente tiene correo) y por WhatsApp automático (si está
     * conectado, "Recibo de pago" aprobado y encendido, y el cliente aceptó).
     */
    fun receipt(biz: Long, repo: Repository, payId: Long, who: String = "Recibos") {
        val st = repo.currentSettings()
        val p = repo.db.fiadoQueries.payById(payId).executeAsOneOrNull() ?: return
        val f = repo.db.fiadoQueries.byId(p.fiadoId).executeAsOneOrNull() ?: return
        val r = repo.fiadoRowSync(f)
        runCatching { s.whatsapp.fiadoReceipt(biz, repo, r, p.amount, r.owed, who) }.onFailure { log.warn("WhatsApp: falló el recibo {}", payId, it) }
        if (!repo.fiadoConfNow().cfg.receiptMail) return
        val to = f.clientEmail.takeIf { it.contains('@') } ?: return
        val name = st.businessName.ifBlank { s.control.business(biz)?.name.orEmpty() }
        val text = Fiados.receiptText(r, name, p.amount, p.fee, p.createdAt, p.creditNumber, st.currencySymbol, r.owed) +
            link(biz, st, f.number).takeIf { it.isNotBlank() }?.let { "\n\nTus cuotas: $it" }.orEmpty()
        if (s.mailer.send(to, "$name · Recibo de tu cuota", text))
            repo.applyLocal(Op.LogFiado(f.id, Fiados.EV_EMAIL, "Recibo por correo (${Money.whole(p.amount, st.currencySymbol)})"), "Recibos", "Nube", MAIN_BRANCH)
    }

    /**
     * El resumen del día para el dueño (90), si lo encendió: lo que vence hoy, los atrasados, lo cobrado ayer, los pagos en
     * línea por revisar y los comprobantes por aprobar. Por correo (al correo de la cuenta) y, si lo pidió y WhatsApp
     * automático está conectado con "Resumen diario" aprobada, por WhatsApp a su número. Devuelve por dónde salió.
     */
    fun daily(biz: Long, repo: Repository, now: Long = System.currentTimeMillis()): List<String> {
        val cfg = repo.fiadoConfNow().cfg
        if (!cfg.dailySummary || !repo.fiadoConfNow().on) return emptyList()
        val st = repo.currentSettings()
        val name = st.businessName.ifBlank { s.control.business(biz)?.name.orEmpty() }
        val day = Time.local(now).date
        val d = repo.fiadoDailySync(day)
        val out = mutableListOf<String>()
        val to = s.control.business(biz)?.let { s.control.account(it.accountId)?.email }?.takeIf { it.contains('@') }
        if (to != null && s.mailer.send(to, "$name · Resumen de fiados", Fiados.dailyText(d, name, day, st.currencySymbol) +
                "\nLos detalles están en Vitrina POS → Fiados de equipos.")) out += "correo"
        if (cfg.summaryWhatsApp && cfg.summaryPhone.isNotBlank() && com.vitrinapos.data.WhatsAppAuto.ready(repo.waConfNow(), com.vitrinapos.data.WhatsAppAuto.Tpl.DAILY)) {
            val t = com.vitrinapos.data.WhatsAppAuto.Tpl.DAILY
            val res = runCatching { s.whatsapp.sendTemplate(biz, repo, t.metaName, com.vitrinapos.data.WhatsAppAuto.LANG, cfg.summaryPhone,
                com.vitrinapos.data.WhatsAppAuto.daily(d, name, day, st.currencySymbol), t.key, null, "Resumen diario") }.getOrNull()
            if (res?.result == WhatsAppCloud.Result.SENT) out += "whatsapp"
        }
        return out
    }

    companion object {
        /** Dónde queda anotado el último día en que salió el resumen del dueño (base central). */
        fun summaryKey(biz: Long) = "fiados.resumen.$biz"

        /** Horas de gracia para ponerse al día si el servidor estuvo apagado a la hora de los recordatorios. */
        const val CATCH_UP = 2

        /** ¿Le toca a esta hora (del negocio)? A su hora o hasta [CATCH_UP] horas después. */
        fun hourDue(remindHour: Int, localHour: Int): Boolean = localHour in remindHour..(remindHour + CATCH_UP)

        /** Dónde queda anotado el último día en que salieron los recordatorios de un negocio (base central). */
        fun doneKey(biz: Long) = "fiados.recordatorios.$biz"

        const val MAX_PHOTO = 3L * 1024 * 1024
        val PHOTO_NAME = Regex("fp_[a-f0-9]{20}\\.(jpg|png|webp)")
    }
}

private suspend fun ApplicationCall.fiadoPage(text: String, type: ContentType) {
    response.headers.append("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'")
    response.headers.append("X-Content-Type-Options", "nosniff")
    response.headers.append("Referrer-Policy", "no-referrer")
    response.headers.append("Cache-Control", if (type == ContentType.Text.Html) "no-store" else "public, max-age=600")
    respondText(text, type)
}

/** La página del cliente (en cualquier dominio del servidor). */
fun Route.fiadoRoutes(f: FiadoCloud) {
    get("/fiado/{id}/{codigo}") { call.fiadoPage(f.page(), ContentType.Text.Html) }
    get("/fiado-app/{archivo}") {
        val (text, type) = f.file(call.parameters["archivo"].orEmpty()) ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody(error = "No existe"))
        call.fiadoPage(text, type)
    }
}

/** Lo que pide la página del cliente (dentro de /v1). [base]: la dirección de los enlaces de pago. */
fun Route.fiadoApi(f: FiadoCloud, base: (ApplicationCall) -> String) {
    get("/fiado/{id}/{codigo}") {
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(f.view(call, call.parameters["id"].orEmpty().take(40), call.parameters["codigo"].orEmpty().take(40)))
    }
    post("/fiado/{id}/{codigo}/pagar") {
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(f.pay(call, call.parameters["id"].orEmpty().take(40), call.parameters["codigo"].orEmpty().take(40), base(call),
            all = call.request.queryParameters["todo"] == "1"))
    }
    get("/fiado/{id}/{codigo}/estado") {
        call.response.headers.append("Cache-Control", "no-store")
        call.respond(f.statement(call, call.parameters["id"].orEmpty().take(40), call.parameters["codigo"].orEmpty().take(40)))
    }
    put("/fiado/{id}/{codigo}/foto") {
        call.respond(f.upload(call, call.parameters["id"].orEmpty().take(40), call.parameters["codigo"].orEmpty().take(40)))
    }
    post("/fiado/{id}/{codigo}/comprobante") {
        f.proof(call, call.parameters["id"].orEmpty().take(40), call.parameters["codigo"].orEmpty().take(40), call.receive<PubFiadoProofReq>())
        call.respond(Message(message = "Recibido: el negocio lo revisa y te confirma"))
    }
    get("/fiado/{id}/{codigo}/logo") {
        val file = f.logo(call, call.parameters["id"].orEmpty().take(40), call.parameters["codigo"].orEmpty().take(40))
        call.response.headers.append("Cache-Control", "private, max-age=86400")
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.respondFile(file)
    }
}
