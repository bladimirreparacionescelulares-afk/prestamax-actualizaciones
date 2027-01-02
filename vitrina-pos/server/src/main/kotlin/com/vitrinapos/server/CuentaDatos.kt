package com.vitrinapos.server

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import com.vitrinapos.data.Hr
import com.vitrinapos.data.Op
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.fiscal.TaxId
import io.ktor.http.HttpStatusCode
import java.io.File
import java.io.OutputStream
import java.io.Writer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Los datos de Mi cuenta (Cuenta.kt): lo que se lee y se guarda en la base central (sesiones web, datos para los recibos,
 * equipos con su versión) y lo que se arma para cada parte del menú. Toda función recibe un negocio ya revisado: que es
 * de la cuenta que entró.
 */
internal class CuentaDatos(private val s: VitrinaServer) {
    private val control get() = s.control

    // ---------- Base central (tablas que no se guardan en memoria: no borran lo guardado de los demás) ----------

    data class AccountRow(val id: Long, val email: String, val name: String, val hash: String, val gen: Int)

    fun account(id: Long): AccountRow? = control.txOwn { c ->
        c.q("SELECT id, correo, nombre, hash_contrasena, web_sesion FROM cuenta WHERE id = ?", id) {
            AccountRow(it.getLong(1), it.getString(2), it.getString(3), it.getString(4), it.getInt(5))
        }.firstOrNull()
    }

    /** "Cerrar Mi cuenta en todos los navegadores". */
    fun closeAll(accountId: Long) = control.txOwn { c -> c.u("UPDATE cuenta SET web_sesion = web_sesion + 1 WHERE id = ?", accountId) }

    /**
     * Los equipos con acceso (con la versión de la app y la última vez que se usaron). Si la versión es más vieja que la
     * publicada, [CuentaEquipo.outdated]; el celular personal de un empleado lleva su nombre.
     */
    fun devices(businessId: Long): List<CuentaEquipo> {
        val rows = control.txOwn { c ->
            c.q("SELECT id, nombre, plataforma, version, ultimo_uso, creado, miembro_usuario FROM equipo WHERE negocio_id = ? AND NOT revocado ORDER BY creado", businessId) {
                val user = it.getLong(7).takeIf { _ -> !it.wasNull() }
                CuentaEquipo(it.getString(1), it.getString(2), it.getString(3).orEmpty(), it.getString(4).orEmpty(), it.getTimestamp(5)?.time, it.getTimestamp(6).time, user != null) to user
            }
        }
        val latest = s.latestKnown().orEmpty()
        val names = if (rows.any { it.second != null } && s.tenants.exists(businessId))
            runCatching { s.tenants.repo(businessId).db.appUserQueries.selectAll().executeAsList().associate { it.id to it.name } }.getOrDefault(emptyMap()) else emptyMap()
        return rows.map { (d, user) ->
            d.copy(user = user?.let { names[it] }.orEmpty(), outdated = latest.isNotBlank() && d.version.isNotBlank() && com.vitrinapos.data.Updater.isNewer(latest, d.version))
        }
    }

    fun billingData(businessId: Long): CuentaFacturas = control.txOwn { c ->
        c.q("SELECT factura_nombre, factura_rnc FROM negocio WHERE id = ?", businessId) { CuentaFacturas(it.getString(1), it.getString(2)) }.firstOrNull() ?: CuentaFacturas()
    }

    /** Guarda el nombre o razón social y el RNC o cédula (validados como en la app: un RNC malo no se guarda). */
    fun saveBillingData(businessId: Long, r: CuentaFacturas): CuentaFacturas {
        val name = r.name.trim().replace(Regex("\\s+"), " ").take(120)
        val digits = TaxId.digits(r.rnc)
        var note = ""
        if (r.rnc.isNotBlank()) {
            val t = TaxId.check(digits)
            when {
                t.kind == TaxId.Kind.OTHER -> throw ApiError(HttpStatusCode.BadRequest, t.message.ifBlank { "Un RNC tiene 9 números y una cédula 11" })
                t.kind == TaxId.Kind.RNC && !t.valid -> throw ApiError(HttpStatusCode.BadRequest, t.message)
                // Algunas cédulas viejas no cumplen el dígito verificador y existen: se guarda con el aviso (como en la app).
                !t.valid -> note = t.message
            }
            if (name.isBlank()) throw ApiError(HttpStatusCode.BadRequest, "Escribe el nombre o la razón social del RNC")
        }
        control.txOwn { c -> c.u("UPDATE negocio SET factura_nombre = ?, factura_rnc = ? WHERE id = ?", name, digits, businessId) }
        return CuentaFacturas(name, digits, note)
    }

    // ---------- Lo que se arma para la página ----------

    fun initials(name: String) = name.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "VP" }

    /** El logo del negocio (Configuración → Negocio en la app), si tiene. */
    fun logo(businessId: Long): File? {
        if (!s.tenants.exists(businessId)) return null
        return runCatching { val repo = s.tenants.repo(businessId); repo.imageFile(repo.currentSettings().logoPath) }.getOrNull()?.takeIf { it.isFile }
    }

    fun negocio(b: Business): CuentaNegocio {
        val e = runCatching { s.entitlements(b.id) }.getOrNull()
        return CuentaNegocio(b.id, b.name, b.type, initials(b.name), logo(b.id) != null, e?.planName.orEmpty(), e?.state.orEmpty())
    }

    fun me(id: Long, email: String, name: String) =
        CuentaYo(name, email, control.businessesOf(id).map { negocio(it) }, Sitio.supportLink(), s.latestKnown().orEmpty())

    fun summary(b: Business): CuentaResumen {
        val e = s.entitlements(b.id)
        val sub = control.subscription(b.id)
        val pays = control.paymentsOf(b.id, 24)
        val trial = sub != null && (sub.trialUntil ?: 0) > (sub.paidUntil ?: 0)
        val last = pays.firstOrNull { it.state == "aprobado" }
        return CuentaResumen(negocio(b), e.planName, e.state, e.until, trial, runCatching { s.billing.amount(b.id, 1) }.getOrDefault(0),
            e.maxDevices, devices(b.id), e.maxUsers, users(b.id), last, pays.count { it.state == "pendiente" },
            s.latestKnown().orEmpty(), e.suspendedReason, billingData(b.id).name.isNotBlank(), last?.let { control.plan(it.plan)?.name ?: it.plan }.orEmpty())
    }

    /** Pagos y recibos: los pagos del plan con el nombre de cada plan y hasta cuándo está pagado (sin la gracia). */
    fun payments(b: Business): CuentaPagos {
        val list = control.paymentsOf(b.id, 200)
        val names = list.map { it.plan }.distinct().associateWith { id -> control.plan(id)?.name ?: id }
        return CuentaPagos(list, names, control.subscription(b.id)?.paidUntil)
    }

    // ---------- Números de la base del negocio (Mis negocios, Usuarios y Exportar) ----------

    /** Una consulta de solo lectura en la base del negocio; [row] lee cada fila. Sin base todavía: lista vacía. */
    private fun <T> read(businessId: Long, sql: String, args: List<Any>, row: (SqlCursor) -> T): List<T> {
        if (!s.tenants.exists(businessId)) return emptyList()
        return s.tenants.use(businessId) { repo ->
            repo.driver.executeQuery(null, sql, { c ->
                val out = ArrayList<T>()
                while (c.next().value) out += row(c)
                QueryResult.Value(out)
            }, args.size) {
                args.forEachIndexed { i, a -> when (a) { is Long -> bindLong(i, a); is Int -> bindLong(i, a.toLong()); else -> bindString(i, a.toString()) } }
            }.value
        }
    }

    private fun number(businessId: Long, sql: String, vararg args: Any): Long = read(businessId, sql, args.toList()) { it.getLong(0) ?: 0L }.firstOrNull() ?: 0L

    /** Exportar mis datos: cuántos productos, clientes y ventas lleva cada hoja (todas las filas, como el Excel). */
    fun counts(businessId: Long) = CuentaConteos(
        number(businessId, "SELECT count(*) FROM product"), number(businessId, "SELECT count(*) FROM client"), number(businessId, "SELECT count(*) FROM sale"),
    )

    /** La tarjeta de un negocio (ya revisado: es de la cuenta) en Mis negocios. */
    fun businessCard(b: Business): CuentaNegocioDatos {
        val e = runCatching { s.entitlements(b.id) }.getOrNull()
        val devs = devices(b.id)
        val since = System.currentTimeMillis() - 30L * 86_400_000
        val users = if (s.tenants.exists(b.id)) runCatching { s.tenants.repo(b.id).db.appUserQueries.selectAll().executeAsList().count { Hr.canEnter(it) } }.getOrDefault(0) else 0
        val type = runCatching { com.vitrinapos.data.BusinessType.valueOf(b.type).title }.getOrDefault("")
        return CuentaNegocioDatos(b.id, type, e?.until, devs.size, e?.maxDevices ?: 0, users,
            number(b.id, "SELECT COALESCE(SUM(total), 0) FROM sale WHERE status <> ? AND createdAt >= ?", com.vitrinapos.data.SaleStatus.VOID, since),
            devs.mapNotNull { it.lastUse }.maxOrNull())
    }

    /**
     * Los planes de su tipo de negocio (de la tabla plan), con el suyo marcado aunque ya no se ofrezca.
     * CAMBIAR DE PLAN: la lógica de cambiar (subir o bajar, descontar lo que le queda) la hace PlanChange.kt (otro
     * compañero); quien integra la conecta aquí y en cuenta.js (busca "Muy pronto podrás cambiarlo aquí").
     */
    fun plans(b: Business): CuentaPlanes {
        val sub = control.subscription(b.id)
        val current = sub?.planId.orEmpty()
        val kind = PlanKinds.of(b.type.ifBlank { null })
        val list = control.plans().filter { (it.public && it.kind == kind) || it.id == current }
        return CuentaPlanes(current, control.plan(current)?.name.orEmpty(), s.entitlements(b.id).until, list.map { p ->
            CuentaPlan(p.id, p.name, p.description, p.monthly, p.yearly, p.maxDevices, p.maxUsers, p.maxBranches,
                (p.modules - Modules.retired).mapNotNull { Billing.MODULE_NAMES[it] }, p.id == current, p.recommended)
        })
    }

    /** El dueño en la base del negocio: el primer administrador (el que se creó con la cuenta). */
    private fun ownerUser(all: List<com.vitrinapos.db.AppUser>) = all.filter { it.role == Roles.ADMIN }.minByOrNull { it.id }?.id

    /**
     * Quién entra al negocio (los usuarios activos), con su correo si tiene acceso con correo. Con [full] (Usuarios y
     * accesos) también los que ya no tienen acceso, cómo entra cada uno, su puesto y teléfono, su última venta y cuántas
     * lleva este mes, y desde cuándo no tiene acceso. Nunca su PIN, cédula, salario ni cuenta de banco.
     */
    fun users(businessId: Long, full: Boolean = false): List<CuentaUsuario> {
        val all = s.tenants.repo(businessId).db.appUserQueries.selectAll().executeAsList()
        val owner = ownerUser(all)
        val emails = control.members(businessId).associateBy { it.userId }
        val admins = all.count { it.role == Roles.ADMIN && Hr.canEnter(it) }
        val shown = if (full) all else all.filter { it.active == 1L }
        // Última venta y ventas de este mes de cada uno (las anuladas no cuentan); desde cuándo no entra (de la actividad).
        val month = java.time.LocalDate.now(Tenants.ZONE).withDayOfMonth(1).atStartOfDay(Tenants.ZONE).toInstant().toEpochMilli()
        val sales = if (!full) emptyMap() else read(businessId,
            "SELECT userId, MAX(createdAt), SUM(CASE WHEN createdAt >= ? THEN 1 ELSE 0 END) FROM sale WHERE status <> ? AND userId IS NOT NULL GROUP BY userId",
            listOf(month, com.vitrinapos.data.SaleStatus.VOID)) { Triple(it.getLong(0) ?: 0L, it.getLong(1), (it.getLong(2) ?: 0L).toInt()) }.associateBy { it.first }
        val offs = if (!full || shown.none { it.active != 1L }) emptyList() else
            read(businessId, "SELECT detail, MAX(createdAt) FROM auditLog WHERE action = ? GROUP BY detail", listOf("Desactivó un usuario")) { (it.getString(0).orEmpty()) to (it.getLong(1) ?: 0L) }
        val ownerEmail = if (full) control.business(businessId)?.let { account(it.accountId)?.email }.orEmpty() else ""
        return shown.sortedWith(compareBy({ it.id != owner }, { it.active != 1L }, { !Hr.canEnter(it) }, { it.name.lowercase() })).map { u ->
            val isOwner = u.id == owner
            val active = u.active == 1L
            val lastAdmin = u.role == Roles.ADMIN && Hr.canEnter(u) && admins <= 1
            val m = emails[u.id]
            val email = if (isOwner && ownerEmail.isNotBlank()) ownerEmail else m?.let { if (it.status == "ACTIVO") it.email else "${it.email} (invitado)" }.orEmpty()
            val base = CuentaUsuario(u.id, u.name, if (isOwner) "Dueño" else Roles.label(u.role), Hr.canEnter(u), email,
                isOwner, active && !isOwner && !lastAdmin, when { isOwner -> "Es el dueño"; lastAdmin -> "Es el único administrador"; !active -> "Se activa en la app"; else -> "" })
            // El puesto ("Recepcionista") sale igual en el Resumen y en Usuarios.
            if (!full) return@map base.copy(jobTitle = u.jobTitle.trim().take(60))
            val access = when {
                !active -> "sin-acceso"; isOwner -> "dueño"; u.usesApp != 1L -> "sin-app"
                m?.status == "ACTIVO" -> "correo"; m != null -> "invitado"; else -> "pin"
            }
            val sale = sales[u.id]
            base.copy(active = active, access = access, jobTitle = u.jobTitle.trim().take(60), phone = u.phone.trim().take(30),
                since = if (u.hiredAt > 0) u.hiredAt else u.createdAt, lastSale = sale?.second, salesMonth = sale?.third ?: 0,
                offSince = if (active) null else offs.filter { (d, _) -> d == u.name || d.startsWith(u.name + " · ") }.maxOfOrNull { it.second })
        }
    }

    /**
     * "Quitar el acceso": desactiva al usuario con la misma operación que la app (Op.SetUserActive y sus reglas: nunca el
     * único administrador). Nunca al dueño. Queda en la actividad ("Desactivó un usuario", desde "Mi cuenta"); sus
     * celulares personales y su correo dejan de entrar (la nube revisa que el usuario siga activo).
     */
    fun removeUser(businessId: Long, userId: Long) {
        val repo = s.tenants.repo(businessId)
        val all = repo.db.appUserQueries.selectAll().executeAsList()
        val u = all.firstOrNull { it.id == userId && it.active == 1L } ?: throw ApiError(HttpStatusCode.NotFound, "Ese usuario ya no tiene acceso")
        if (u.id == ownerUser(all)) throw ApiError(HttpStatusCode.Forbidden, "Al dueño del negocio no se le quita el acceso")
        repo.applyLocal(Op.SetUserActive(u.id, false, "Dueño"), "Dueño", "Mi cuenta")
    }

    // ---------- El recibo ----------

    private fun esc(x: String) = x.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun methodName(m: String) = when {
        m.startsWith("tarjeta") || m == "azul" || m == "cardnet" -> "Tarjeta"
        m == "paypal" -> "PayPal"
        m == "transferencia" -> "Transferencia"
        m == "manual" -> "Registrado por Vitrina POS"
        else -> m.replaceFirstChar { it.uppercase() }
    }

    /** El recibo de un pago aprobado del negocio: una página para imprimir o guardar en PDF. */
    fun receiptHtml(b: Business, paymentId: Long): String {
        val p = control.payment(paymentId)?.takeIf { it.businessId == b.id } ?: throw ApiError(HttpStatusCode.NotFound, "Ese pago no existe")
        val v = Sitio.vars()
        val fac = billingData(b.id)
        val ver = com.vitrinapos.AppInfo.VERSION
        val head = """<!doctype html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Recibo ${p.id} · ${esc(b.name)} · Vitrina POS</title><meta name="robots" content="noindex"><link rel="stylesheet" href="/cuenta/a/cuenta.css?v=$ver"></head><body class="rcb">"""
        if (p.state != "aprobado") return head + """<main class="rc"><h1>Recibo</h1><p>${if (p.state == "pendiente") "Este pago está <b>por aprobar</b>: el recibo sale cuando lo aprobemos." else "Este pago fue <b>rechazado</b>${if (p.note.isNotBlank()) ": " + esc(p.note) else ""}."}</p>
<p class="noprint"><a href="/cuenta#pagos">← Volver a Mi cuenta</a></p></main></body></html>"""
        val planName = control.plan(p.plan)?.name ?: p.plan
        val who = fac.name.ifBlank { b.name }
        val rows = buildList {
            add("Fecha" to Billing.date(p.resolvedAt ?: p.at))
            add("Concepto" to "Plan $planName de Vitrina POS · ${Billing.months(p.months)}")
            p.until?.let { add("Pagado hasta" to Billing.date(it)) }
            add("Forma de pago" to (methodName(p.method) + (if (p.card.isNotBlank()) " · ${p.card}" else "")))
            if (p.reference.isNotBlank()) add("Referencia" to p.reference)
            if (p.order.isNotBlank()) add("Orden" to p.order)
            if (p.usd > 0) add("Cobrado en dólares" to Billing.usdText(p.usd))
        }
        val legal = v["LEGAL"].orEmpty().ifBlank { "Vitrina POS" }
        return head + """<main class="rc">
<div class="rh"><div><img src="/sitio/a/logo.svg?v=$ver" alt="" width="40" height="40"><b>${esc(legal)}</b>${v["RNC"].orEmpty().takeIf { it.isNotBlank() }?.let { "<small>RNC ${esc(it)}</small>" }.orEmpty()}</div>
<div class="rn"><span>Recibo de pago</span><b>N.º ${p.id}</b></div></div>
<div class="rto"><span>Recibido de</span><b>${esc(who)}</b>${if (fac.rnc.isNotBlank()) "<small>${if (fac.rnc.length == 9) "RNC" else "Cédula"} ${esc(TaxId.format(fac.rnc))}</small>" else ""}${if (fac.name.isNotBlank() && fac.name != b.name) "<small>Negocio: ${esc(b.name)}</small>" else ""}</div>
<table class="rt">${rows.joinToString("") { (k, x) -> "<tr><td>${esc(k)}</td><td>${esc(x)}</td></tr>" }}<tr class="tot"><td>Total pagado</td><td>${esc(Billing.money(p.amount))}</td></tr></table>
<p class="rf">Gracias por usar Vitrina POS.${v["CORREO"].orEmpty().takeIf { it.isNotBlank() }?.let { " · ${esc(it)}" }.orEmpty()}${v["WHATSAPP"].orEmpty().takeIf { it.isNotBlank() }?.let { " · WhatsApp ${esc(it)}" }.orEmpty()}</p>
<p class="noprint acts"><button class="bt" type="button" data-print>Imprimir / Guardar PDF</button> <a class="ob" href="/cuenta#pagos">Volver a Mi cuenta</a></p>
</main><script src="/cuenta/a/cuenta.js?v=$ver"></script></body></html>"""
    }
}

/**
 * Exportar mis datos: un Excel (.xlsx) con tres hojas (Productos, Clientes, Ventas). Se escribe directo a la respuesta
 * mientras se lee la base de a [PAGE] filas: un negocio con cientos de miles de ventas no llena la memoria del servidor.
 */
internal object CuentaExportar {
    private const val PAGE = 1000

    /** "vitrina-spa-armonia-2026-12-28.xlsx" (sin acentos ni espacios: así lo guarda bien cualquier navegador). */
    fun fileName(name: String): String {
        val slug = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "negocio" }
        return "vitrina-$slug-${java.time.LocalDate.now(Tenants.ZONE)}.xlsx"
    }

    private class Sheet(val name: String, val headers: List<String>, val widths: List<Int>, val numeric: Set<Int>, val sql: String, val row: (SqlCursor) -> List<Any?>)

    private fun date(ms: Long?) = ms?.let { java.time.Instant.ofEpochMilli(it).atZone(Tenants.ZONE).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) }.orEmpty()
    private fun money(c: Long?) = (c ?: 0L) / 100.0

    private val sheets = listOf(
        Sheet("Productos", listOf("Código", "Nombre", "Categoría", "Precio", "Costo", "Existencia", "Unidad", "Activo"), listOf(18, 44, 22, 12, 12, 12, 9, 8), setOf(3, 4, 5),
            "SELECT p.id, p.code, p.name, COALESCE(c.name, ''), p.price, p.cost, p.stock, p.unit, p.active FROM product p LEFT JOIN category c ON c.id = p.categoryId WHERE p.id > ? ORDER BY p.id LIMIT $PAGE") { c ->
            listOf(c.getString(1), c.getString(2), c.getString(3), money(c.getLong(4)), money(c.getLong(5)), c.getDouble(6), c.getString(7), if (c.getLong(8) == 1L) "Sí" else "No")
        },
        Sheet("Clientes", listOf("Nombre", "Teléfono", "Correo", "Cédula o RNC", "Dirección", "Archivado"), listOf(34, 16, 28, 16, 40, 10), emptySet(),
            "SELECT id, name, phone, email, docId, address, archived FROM client WHERE id > ? ORDER BY id LIMIT $PAGE") { c ->
            listOf(c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), if (c.getLong(6) == 1L) "Sí" else "No")
        },
        Sheet("Ventas", listOf("Número", "Fecha", "Cliente", "Forma de pago", "Subtotal", "Descuento", "ITBIS", "Total", "Estado", "Atendió"),
            listOf(10, 17, 30, 18, 12, 12, 12, 12, 10, 20), setOf(0, 4, 5, 6, 7),
            "SELECT id, number, createdAt, clientName, paymentMethod, gross, discount, tax, total, status, userName FROM sale WHERE id > ? ORDER BY id LIMIT $PAGE") { c ->
            listOf(c.getLong(1)?.toDouble(), date(c.getLong(2)), c.getString(3), c.getString(4), money(c.getLong(5)), money(c.getLong(6)), money(c.getLong(7)), money(c.getLong(8)),
                if (c.getString(9) == com.vitrinapos.data.SaleStatus.VOID) "Anulada" else "Hecha", c.getString(10))
        },
    )

    /** Una página de filas después de [after] (la primera columna de la consulta es el id): (último id, filas). */
    private fun page(repo: Repository, sh: Sheet, after: Long): Pair<Long, List<List<Any?>>> =
        repo.driver.executeQuery(null, sh.sql, { c ->
            var last = after
            val out = ArrayList<List<Any?>>(PAGE)
            while (c.next().value) { last = c.getLong(0) ?: last; out += sh.row(c) }
            QueryResult.Value(last to out)
        }, 1) { bindLong(0, after) }.value

    fun write(repo: Repository, out: OutputStream) {
        val z = ZipOutputStream(java.io.BufferedOutputStream(out, 64 * 1024))
        val w = z.writer(Charsets.UTF_8).buffered(32 * 1024)
        fun entry(name: String, body: (Writer) -> Unit) { z.putNextEntry(ZipEntry(name)); body(w); w.flush(); z.closeEntry() }
        val x = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" + "\n"
        entry("[Content_Types].xml") { it.write(x + """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""" +
            sheets.indices.joinToString("") { i -> """<Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } + "</Types>") }
        entry("_rels/.rels") { it.write(x + """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""") }
        entry("xl/workbook.xml") { it.write(x + """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""" +
            sheets.withIndex().joinToString("") { (i, sh) -> """<sheet name="${sh.name}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" } + "</sheets></workbook>") }
        entry("xl/_rels/workbook.xml.rels") { it.write(x + """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            sheets.indices.joinToString("") { i -> """<Relationship Id="rId${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${i + 1}.xml"/>""" } +
            """<Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""") }
        // Estilo 1: encabezado en negrita con fondo; estilo 2: números con dos decimales y comas.
        entry("xl/styles.xml") { it.write(x + """<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FFDCEFE9"/></patternFill></fill></fills><borders count="1"><border/></borders><cellStyleXfs count="1"><xf/></cellStyleXfs><cellXfs count="3"><xf/><xf fontId="1" fillId="2" applyFont="1" applyFill="1"/><xf numFmtId="4" applyNumberFormat="1"/></cellXfs></styleSheet>""") }
        sheets.forEachIndexed { si, sh ->
            entry("xl/worksheets/sheet${si + 1}.xml") { o ->
                o.write(x + """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>""")
                sh.widths.forEachIndexed { i, wd -> o.write("""<col min="${i + 1}" max="${i + 1}" width="$wd" customWidth="1"/>""") }
                o.write("</cols><sheetData>")
                var r = 1
                o.write("""<row r="1">"""); sh.headers.forEachIndexed { c, h -> o.write("""<c r="${col(c)}1" t="inlineStr" s="1"><is><t>${xml(h)}</t></is></c>""") }; o.write("</row>")
                var after = 0L
                while (true) {
                    val (last, rows) = page(repo, sh, after)
                    for (row in rows) {
                        r++
                        o.write("""<row r="$r">""")
                        row.forEachIndexed { c, v ->
                            val ref = col(c) + r
                            when {
                                v is Double && c in sh.numeric -> o.write("""<c r="$ref" s="${if (sh.name == "Ventas" && c == 0) 0 else 2}"><v>${if (v.isFinite()) v else 0.0}</v></c>""")
                                v is Double -> o.write("""<c r="$ref"><v>${if (v.isFinite()) v else 0.0}</v></c>""")
                                v != null && v.toString().isNotEmpty() -> o.write("""<c r="$ref" t="inlineStr"><is><t xml:space="preserve">${xml(v.toString())}</t></is></c>""")
                            }
                        }
                        o.write("</row>")
                    }
                    if (rows.size < PAGE || last == after) break
                    after = last
                }
                o.write("</sheetData></worksheet>")
            }
        }
        z.finish()
        z.flush()
    }

    private fun col(i: Int): String { var n = i + 1; val sb = StringBuilder(); while (n > 0) { val m = (n - 1) % 26; sb.insert(0, ('A' + m)); n = (n - 1) / 26 }; return sb.toString() }

    /** Texto seguro dentro del XML (sin caracteres de control, que Excel no abre). */
    private fun xml(t: String): String = buildString(t.length) {
        for (ch in t) when {
            ch == '&' -> append("&amp;"); ch == '<' -> append("&lt;"); ch == '>' -> append("&gt;"); ch == '"' -> append("&quot;")
            ch < ' ' && ch != '\t' && ch != '\n' && ch != '\r' -> {}
            else -> append(ch)
        }
    }
}
