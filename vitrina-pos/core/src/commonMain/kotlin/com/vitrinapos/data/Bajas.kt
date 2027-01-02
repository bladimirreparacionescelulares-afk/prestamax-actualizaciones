package com.vitrinapos.data

import app.cash.sqldelight.db.QueryResult
import com.vitrinapos.db.AppUser

/**
 * Bajas sin perder el historial (67): desactivar, reactivar y eliminar usuarios, archivar y recuperar clientes, y "Quitar
 * saldo" a favor. Todo pasa por operaciones con su permiso y queda en la actividad.
 *
 * - Un usuario desactivado no entra en ningún equipo (PIN, red del local ni la nube con su correo) y no sale en las
 *   listas (vendedor, técnico, ponchador, nómina…); sus ventas, cierres, ponches y comisiones se quedan. Nadie se desactiva
 *   a sí mismo y el negocio no se queda sin un administrador que entre.
 * - "Eliminar" un usuario o un cliente solo se puede si nunca hizo nada en Vitrina ([userHistorySync], [clientHistorySync]):
 *   lo demás se desactiva o se archiva.
 * - Un cliente archivado no sale en Clientes, al elegir cliente ni en las búsquedas; sus ventas siguen con su nombre y se
 *   puede recuperar. No se archiva ni se elimina con saldo a favor ni con ventas a crédito pendientes.
 */
object Bajas {
    /** Un principal de antes no conoce estas operaciones. */
    fun needsNewPrincipal(op: Op): Boolean =
        op is Op.SetUserActive || op is Op.DeleteUser || op is Op.SetClientArchived || op is Op.RemoveClientCredit

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para desactivar usuarios, archivar clientes o quitar saldo a favor"

    /** Lo que impide archivar o eliminar un cliente: su saldo a favor y lo que debe en ventas a crédito. */
    data class ClientBlock(val credit: Long, val debt: Long) {
        val blocked get() = credit > 0 || debt > 0
    }

    /** Eventos de Recursos Humanos que se anotan solos al crear o editar la ficha (no son historial de la persona). */
    private val automaticHrEvents = setOf(Hr.EV_HIRED, Hr.EV_STATUS, Hr.EV_CHANGE)

    internal fun isAutomaticHrEvent(kind: String) = kind in automaticHrEvents

    /**
     * Una lista de nombres de Configuración (lavadores, terapeutas) sin los de usuarios desactivados: si el nombre es el
     * de un usuario desactivado (y de ningún activo), no sale para elegir. Los que no son usuarios se quedan.
     */
    fun <T> withoutInactive(list: List<T>, users: List<AppUser>, name: (T) -> String): List<T> {
        fun norm(x: String) = x.trim().lowercase()
        val off = users.filter { it.active != 1L }.map { norm(it.name) }.toSet()
        if (off.isEmpty()) return list
        val on = users.filter { it.active == 1L }.map { norm(it.name) }.toSet()
        return list.filter { val n = norm(name(it)); n !in off || n in on }
    }

    /** "ventas, ponches y actividad". */
    fun list(parts: List<String>): String = when (parts.size) {
        0 -> ""
        1 -> parts[0]
        else -> parts.dropLast(1).joinToString(", ") + " y " + parts.last()
    }
}

private fun Repository.countWhere(sql: String, id: Long? = null, text: String? = null): Long =
    runCatching {
        driver.executeQuery(null, sql, { c -> QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L) }, 1) {
            if (id != null) bindLong(0, id) else bindString(0, text)
        }.value
    }.getOrDefault(1L) // Si no se pudo revisar, se toma como que tiene historial (no se borra).

/**
 * Lo que un usuario ya hizo en Vitrina ("ventas", "ponches"…). Vacío = nunca hizo nada y se puede eliminar.
 * Se revisa por su número y, donde solo se guarda el nombre (cajas, movimientos, actividad…), por su nombre.
 */
internal fun Repository.userHistorySync(u: AppUser): List<String> {
    val out = LinkedHashSet<String>()
    fun byId(what: String, vararg tables: String) { if (tables.any { countWhere("SELECT COUNT(*) FROM $it = ?", id = u.id) > 0 }) out += what }
    fun byName(what: String, vararg tables: String) {
        val name = u.name.trim()
        if (name.isNotEmpty() && tables.any { countWhere("SELECT COUNT(*) FROM $it = ?", text = name) > 0 }) out += what
    }
    byId("ventas", "sale WHERE userId", "sale WHERE sellerId", "saleOrder WHERE sellerId")
    byName("ventas", "sale WHERE userName", "sale WHERE sellerName")
    byId("ponches", "timeClock WHERE userId")
    byName("cierres de caja", "cashSession WHERE userName", "cashMove WHERE userName", "cashCount WHERE userName")
    byId("nómina", "advance WHERE userId", "severance WHERE userId", "vacation WHERE userId", "payrollAdjust WHERE userId", "commissionPay WHERE userId",
        "hrDoc WHERE userId", "hrOvertime WHERE userId")
    if (db.payrollQueries.payrollsAll().executeAsList().any { p -> Payroll.decodeLines(p.lines).any { it.userId == u.id } }) out += "nómina"
    if (db.hrQueries.eventsOf(u.id).executeAsList().any { !Bajas.isAutomaticHrEvent(it.kind) }) out += "nómina"
    byName("taller", "repairOrder WHERE technician", "repairEvent WHERE userName", "repairLine WHERE userName")
    byName("actividad", "auditLog WHERE userName", "stockMove WHERE userName", "purchase WHERE userName", "saleReturn WHERE userName", "quote WHERE userName",
        "washTicket WHERE userName", "creditPayment WHERE userName", "clientCredit WHERE userName", "pointMove WHERE userName", "transfer WHERE userName", "payable WHERE userName",
        "stockCount WHERE userName", "breakdown WHERE userName")
    return out.toList()
}

/** Lo que un cliente ya tiene en Vitrina ("ventas", "cotizaciones"…). Vacío = nunca compró nada y se puede eliminar. */
internal fun Repository.clientHistorySync(clientId: Long): List<String> {
    val out = LinkedHashSet<String>()
    fun has(what: String, vararg tables: String) { if (tables.any { countWhere("SELECT COUNT(*) FROM $it WHERE clientId = ?", id = clientId) > 0 }) out += what }
    has("ventas", "sale", "saleOrder")
    has("cotizaciones", "quote")
    has("taller", "repairOrder")
    has("saldo a favor", "clientCredit")
    has("puntos", "pointMove")
    has("abonos", "creditPayment")
    has("citas", "appointment")
    has("paquetes", "clientPackage")
    has("membresía", "membership", "washMember", "autoPay")
    has("lavados", "washTicket")
    has("tarjetas de regalo", "giftCard")
    has("cobros", "payLink")
    return out.toList()
}

/** Saldo a favor y deuda de un cliente (lo que impide archivarlo o eliminarlo). */
internal fun Repository.clientBlockSync(clientId: Long): Bajas.ClientBlock {
    // Deudas sin venta del negocio (69): también se cobran antes (las personales no frenan nada: no son del negocio).
    val debts = db.debtQueries.byClient(clientId).executeAsList().filter { it.status == Debts.OPEN && !Debts.isPersonal(it.kind) }.sumOf { it.balance }
    return Bajas.ClientBlock(creditBalanceSync(clientId), db.saleQueries.balanceOfClient(clientId).executeAsOne() + debts)
}

private fun Repository.blockText(name: String, b: Bajas.ClientBlock, what: String): String {
    val sym = currentSettings().currencySymbol
    return when {
        b.credit > 0 -> "$name tiene ${Money.format(b.credit, sym)} de saldo a favor: devuélveselo o quítalo antes de $what"
        else -> "$name debe ${Money.format(b.debt, sym)} al negocio (ventas a crédito o deudas): primero se cobra"
    }
}

/** ¿Es el único administrador que entra al programa? */
private fun Repository.lastAdmin(u: AppUser): Boolean = u.role == Roles.ADMIN && Hr.canEnter(u) &&
    db.appUserQueries.selectAll().executeAsList().none { it.id != u.id && Hr.canEnter(it) && it.role == Roles.ADMIN }

internal fun Repository.setUserActiveLocal(op: Op.SetUserActive, now: Long) {
    val u = db.appUserQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
    if ((u.active == 1L) == op.active) return
    if (!op.active) {
        if (op.byId != null && op.byId == u.id) throw RuleException("No puedes desactivarte a ti mismo")
        if (lastAdmin(u)) throw RuleException("${u.name} es el único administrador: crea otro antes de desactivarlo")
    } else {
        // Dos usuarios con el mismo nombre se confunden al elegir quién entra.
        db.appUserQueries.selectAll().executeAsList()
            .firstOrNull { it.id != u.id && it.active == 1L && it.name.trim().equals(u.name.trim(), ignoreCase = true) }
            ?.let { throw RuleException("Ya hay otro usuario activo llamado ${it.name}. Cámbiale el nombre a uno de los dos antes de reactivarlo.") }
    }
    db.appUserQueries.update(u.name, u.role, if (op.active) 1 else 0, u.id)
    HrBook.event(this, u.id, Hr.EV_STATUS, if (op.active) "Activado otra vez" else "Desactivado", "", 0, now, op.by)
}

internal fun Repository.deleteUserLocal(op: Op.DeleteUser) {
    val u = db.appUserQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese usuario no existe")
    if (op.byId != null && op.byId == u.id) throw RuleException("No puedes eliminarte a ti mismo")
    if (lastAdmin(u)) throw RuleException("${u.name} es el único administrador: no se puede eliminar")
    val history = userHistorySync(u)
    if (history.isNotEmpty()) throw RuleException("${u.name} ya tiene ${Bajas.list(history)} en Vitrina: desactívalo en vez de eliminarlo (su historial se queda)")
    // Lo que se anotó solo al crearlo (entró a trabajar, cambios de su ficha) se va con él.
    driver.execute(null, "DELETE FROM hrEvent WHERE userId = ?", 1) { bindLong(0, u.id) }
    driver.execute(null, "DELETE FROM appUser WHERE id = ?", 1) { bindLong(0, u.id) }
}

internal fun Repository.setClientArchivedLocal(op: Op.SetClientArchived) {
    val c = db.clientQueries.selectById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese cliente no existe")
    if ((c.archived == 1L) == op.archived) return
    if (op.archived) {
        val b = clientBlockSync(c.id)
        if (b.blocked) throw RuleException(blockText(c.name, b, "archivarlo"))
    }
    db.clientQueries.setArchived(if (op.archived) 1 else 0, c.id)
}

internal fun Repository.deleteClientLocal(op: Op.DeleteClient) {
    val c = db.clientQueries.selectById(op.id).executeAsOneOrNull() ?: return
    val b = clientBlockSync(c.id)
    if (b.blocked) throw RuleException(blockText(c.name, b, "eliminarlo"))
    val history = clientHistorySync(c.id)
    if (history.isNotEmpty()) throw RuleException("${c.name} ya tiene ${Bajas.list(history)}: archívalo en vez de eliminarlo (sus ventas se quedan con su nombre)")
    db.clientQueries.delete(c.id)
}
