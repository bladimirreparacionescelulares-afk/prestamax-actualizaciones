package com.vitrinapos.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import com.vitrinapos.db.AppUser
import com.vitrinapos.net.Crypto
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.long

/**
 * Recursos Humanos (59): cómo se aplican sus operaciones (en este equipo, el principal de la red o la nube, siempre
 * dentro de la transacción de [Repository.applyLocalOnce]) y lo que usan las pantallas.
 */
object HrBook {
    private fun Repository.who(by: String) = by.ifBlank { userName }

    /** Anota algo en el historial del empleado. */
    fun event(r: Repository, userId: Long, kind: String, title: String, detail: String = "", amount: Long = 0, now: Long = Time.now(), by: String = "", day: String = "") {
        r.db.hrQueries.eventInsert(userId, kind, title.take(120), detail.take(300), amount, day, by.ifBlank { r.userName }, now)
    }

    private fun Repository.user(id: Long): AppUser = db.appUserQueries.selectById(id).executeAsOneOrNull() ?: throw RuleException("Ese empleado no existe")
    private fun Repository.sym() = currentSettings().currencySymbol
    private fun day(t: String): LocalDate = runCatching { LocalDate.parse(t) }.getOrNull() ?: throw RuleException("Revisa la fecha")

    fun apply(r: Repository, op: Op.HrOp, now: Long): JsonElement = with(r) {
        when (op) {
            is Op.SaveEmployee -> JsonPrimitive(saveEmployee(op, now))
            is Op.SaveLeave -> {
                val u = user(op.userId)
                if (op.kind !in Hr.leaveKinds) throw RuleException("Elige qué tipo de permiso es")
                val a = day(op.fromDay); val b = day(op.toDay)
                if (b < a) throw RuleException("La fecha de regreso va después de la de salida")
                if (op.days !in 1..60) throw RuleException("Revisa los días del permiso")
                if (op.kind == Hr.VACATION) {
                    // No se dan (ni se piden) más días de los que le quedan; el pedido se revisa otra vez al aprobarlo.
                    val bal = Hr.vacationBalance(u.hiredAt, db.payrollQueries.leaves().executeAsList().filter { it.userId == u.id })
                    if (u.hiredAt <= 0) throw RuleException("Ponle a ${u.name} la fecha de entrada en su ficha para saber cuántos días le tocan")
                    if (bal.entitled == 0) throw RuleException("${u.name} todavía no cumple un año: las vacaciones le tocan desde el ${bal.nextFrom?.let { Time.date(Time.startOfDay(it)) }}")
                    if (op.days > bal.left) throw RuleException("A ${u.name} le quedan ${bal.left} días de vacaciones")
                }
                // Lo mismo dos veces (otro equipo o un toque repetido): no se repite.
                db.payrollQueries.leaves().executeAsList().firstOrNull {
                    it.userId == u.id && it.status != Hr.DENIED && it.fromDay <= op.toDay && it.toDay >= op.fromDay
                }?.let { throw RuleException("${u.name} ya tiene ${Hr.leaveLabel(it.kind).lowercase()} esos días") }
                val status = if (op.request) Hr.REQUESTED else Hr.APPROVED
                db.payrollQueries.leaveInsert(u.id, op.fromDay, op.toDay, op.days.toLong(), op.note.trim().take(160), now, op.kind, status,
                    if (op.halfDay) 1 else 0, who(op.by), if (op.request) "" else who(op.by), if (op.request) null else now)
                val id = lastRowId()
                if (!op.request) event(r, u.id, Hr.EV_LEAVE, "${Hr.leaveLabel(op.kind)} · ${leaveRange(op.fromDay, op.toDay)}", daysText(op.days, op.halfDay), 0, now, op.by, op.fromDay)
                JsonPrimitive(id)
            }
            is Op.DecideLeave -> {
                val l = db.payrollQueries.leaveById(op.id).executeAsOneOrNull()?.takeIf { it.voided == 0L } ?: throw RuleException("Ese pedido ya no existe")
                if (l.status != Hr.REQUESTED) throw RuleException(if (l.status == Hr.APPROVED) "Ese pedido ya se aprobó" else "Ese pedido ya se negó")
                val u = user(l.userId)
                if (op.approve && l.kind == Hr.VACATION) {
                    val bal = Hr.vacationBalance(u.hiredAt, db.payrollQueries.leaves().executeAsList().filter { it.userId == u.id })
                    if (l.days > bal.left) throw RuleException("A ${u.name} le quedan ${bal.left} días de vacaciones")
                }
                db.payrollQueries.leaveDecide(if (op.approve) Hr.APPROVED else Hr.DENIED, who(op.by), now, l.id)
                event(r, u.id, Hr.EV_LEAVE, (if (op.approve) "Aprobado: " else "No aprobado: ") + "${Hr.leaveLabel(l.kind).lowercase()} · ${leaveRange(l.fromDay, l.toDay)}",
                    listOf(daysText(l.days.toInt(), l.halfDay == 1L), op.note.trim()).filter { it.isNotBlank() }.joinToString(" · "), 0, now, op.by, l.fromDay)
                JsonNull
            }
            is Op.VoidLeave -> {
                val l = db.payrollQueries.leaveById(op.id).executeAsOneOrNull()?.takeIf { it.voided == 0L } ?: throw RuleException("Ese permiso ya no existe")
                db.payrollQueries.vacationVoid(l.id)
                if (l.status == Hr.APPROVED) event(r, l.userId, Hr.EV_LEAVE, "Quitado: ${Hr.leaveLabel(l.kind).lowercase()} · ${leaveRange(l.fromDay, l.toDay)}", "", 0, now, op.by, l.fromDay)
                JsonNull
            }
            is Op.GiveRaise -> {
                val u = user(op.userId)
                if (op.salary !in 1..100_000_000L) throw RuleException("Escribe el salario nuevo")
                if (op.salary == u.salary) throw RuleException("Ese ya es su salario")
                val d = day(op.day)
                if (Time.startOfDay(d) > now + 366L * 86_400_000L) throw RuleException("Revisa la fecha del aumento")
                db.appUserQueries.setSalary(op.salary, u.id)
                val pct = if (u.salary > 0) Math.round((op.salary - u.salary) * 1000.0 / u.salary) / 10.0 else 0.0
                event(r, u.id, Hr.EV_RAISE, (if (op.salary > u.salary) "Aumento a " else "Salario cambiado a ") + Money.format(op.salary, sym()),
                    listOfNotNull(if (u.salary > 0) "antes ${Money.format(u.salary, sym())}" + (if (pct > 0) " (+${pct.toString().removeSuffix(".0")} %)" else "") else null,
                        "desde el ${Time.date(Time.startOfDay(d))}", op.note.trim().takeIf { it.isNotBlank() }).joinToString(" · "),
                    op.salary, Time.startOfDay(d).coerceAtMost(now), op.by, op.day)
                JsonNull
            }
            is Op.RepayAdvance -> {
                val a = db.payrollQueries.advanceById(op.id).executeAsOneOrNull() ?: throw RuleException("Ese préstamo ya no existe")
                val left = a.amount - a.paidBack
                if (left <= 0) throw RuleException("Ese préstamo ya está pagado")
                if (op.amount <= 0 || op.amount > left) throw RuleException("Puede pagar hasta ${Money.format(left, sym())}")
                if (op.toCash && op.bank != null) throw RuleException("Elige a dónde entra: a la caja o al banco")
                val what = (if (a.kind == Hr.LOAN) "Pago de préstamo de " else "Pago de avance de ") + a.userName
                if (op.toCash) {
                    val session = db.cashSessionQueries.selectOpen(op.deviceId).executeAsOneOrNull() ?: throw RuleException("La caja de este equipo está cerrada: ábrela para recibir el pago")
                    db.cashSessionQueries.insertMove(session.id, CashMoveType.IN, op.amount, what, who(op.by), now)
                    db.cashSessionQueries.setLastMove("", "advanceRepay")
                }
                if (op.bank != null) {
                    val acc = db.bankQueries.accountById(op.bank.accountId).executeAsOneOrNull()?.takeIf { it.kind == Banks.BANK && it.active == 1L }
                        ?: throw RuleException("Elige el banco donde entra el pago")
                    addBankMove(acc.id, op.amount, Banks.INCOME, Banks.OK, null, null, null, op.bank.ref.trim().take(40), what, op.deviceId, who(op.by), now,
                        op.bank.method.takeIf { it in Banks.forms } ?: Banks.FORM_TRANSFER, "advanceRepay:${a.id}", "")
                }
                db.payrollQueries.advancePay(op.amount, a.id)
                event(r, a.userId, Hr.EV_REPAY, (if (op.amount == left) "Saldó el " else "Abonó al ") + (if (a.kind == Hr.LOAN) "préstamo" else "avance"),
                    "${Money.format(op.amount, sym())} · " + (if (op.toCash) "en la caja" else if (op.bank != null) "al banco" else "por fuera") +
                        (if (op.amount < left) " · queda ${Money.format(left - op.amount, sym())}" else ""), op.amount, now, op.by)
                JsonNull
            }
            is Op.SaveOvertime -> {
                if (op.voidId != null) {
                    val o = db.hrQueries.overtimeById(op.voidId).executeAsOneOrNull() ?: throw RuleException("Esas horas ya no existen")
                    if (payrollCovers(r, o.userId, o.day)) throw RuleException("Esas horas ya se pagaron en la nómina")
                    db.hrQueries.overtimeVoid(o.id)
                    JsonNull
                } else {
                    val u = user(op.userId)
                    val d = day(op.day)
                    if (Time.startOfDay(d) > now) throw RuleException("Las horas extras se anotan el día que se trabajan")
                    if (op.minutes !in 1..16 * 60) throw RuleException("Revisa las horas extras (hasta 16 en un día)")
                    if (payrollCovers(r, u.id, op.day)) throw RuleException("La nómina de ese día ya se pagó")
                    db.hrQueries.overtimeInsert(u.id, op.day, op.minutes.toLong(), op.note.trim().take(120), who(op.by), now)
                    JsonPrimitive(lastRowId())
                }
            }
            is Op.SaveHrDoc -> {
                if (op.voidId != null) {
                    val d = db.hrQueries.docById(op.voidId).executeAsOneOrNull() ?: throw RuleException("Ese documento ya no existe")
                    db.hrQueries.docVoid(d.id)
                    event(r, d.userId, Hr.EV_DOC, "Quitó un documento", d.name, 0, now, op.by)
                    JsonNull
                } else {
                    val u = user(op.userId)
                    if (op.kind !in Hr.docKinds) throw RuleException("Elige qué documento es")
                    if (op.file.isBlank() || op.file.length > 80 || op.file.any { !(it.isLetterOrDigit() || it in "_.-") }) throw RuleException("El archivo no es válido")
                    val name = op.name.trim().take(60).ifBlank { Hr.docLabel(op.kind) }
                    db.hrQueries.docInsert(u.id, op.kind, name, op.file, who(op.by), now)
                    val id = lastRowId()
                    event(r, u.id, Hr.EV_DOC, "Agregó un documento", name, 0, now, op.by)
                    JsonPrimitive(id)
                }
            }
            is Op.SetPunchPin, is Op.PrintCarnet, is Op.VoidPunch, is Op.SetPonchador -> Ponchador.apply(r, op, now)
            is Op.MarkPayslipSent -> {
                val u = user(op.userId)
                event(r, u.id, Hr.EV_PAYSLIP, "Volante enviado por ${op.via.take(20)}", Hr.periodLabel(op.from, op.to), 0, now, op.by)
                JsonNull
            }
        }
    }

    /** La nómina que cubre ese día para ese empleado ya se pagó. */
    internal fun payrollCovers(r: Repository, userId: Long, day: String): Boolean {
        val at = Time.startOfDay(LocalDate.parse(day))
        return r.db.payrollQueries.payrollsAll().executeAsList().any { p -> at >= p.fromAt && at < p.toAt && Payroll.decodeLines(p.lines).any { it.userId == userId } }
    }

    private fun Repository.saveEmployee(op: Op.SaveEmployee, now: Long): Long {
        val old = op.e.id?.let { user(it) }
        // Sin [Op.SaveEmployee.access], la entrada al programa (usa el programa, rol y PIN) se queda como estaba.
        val e = if (op.access) op.e else op.e.copy(usesApp = old?.usesApp == 1L, role = old?.role ?: Roles.SELLER)
        Hr.problem(e, now)?.let { throw RuleException(it) }
        val name = e.name.trim().replace(Regex("\\s+"), " ").take(60)
        // Dos personas con el mismo nombre se confunden (al elegir quién entra, en la nómina y en los volantes).
        db.appUserQueries.selectAll().executeAsList()
            .firstOrNull { it.id != e.id && it.active == 1L && it.name.trim().equals(name, ignoreCase = true) }
            ?.let { throw RuleException("Ya hay un empleado llamado ${it.name}. Usa otro nombre (por ejemplo, con el segundo apellido).") }
        e.workArea?.takeIf { it > 0 }?.let { a -> db.areaQueries.selectById(a).executeAsOneOrNull() ?: throw RuleException("Esa área no existe") }
        // El PIN: se pide al encender "Usa el programa" (si no tenía); apagado, se borra (nunca podrá entrar).
        val pin = when {
            !e.usesApp -> ""
            op.pinHash != null && op.access -> op.pinHash
            old != null && old.usesApp == 1L && old.pinHash.isNotBlank() -> old.pinHash
            old != null && old.usesApp == 1L -> old.pinHash
            else -> throw RuleException("Ponle un PIN para que pueda entrar al programa")
        }
        if (op.pinHash != null && e.usesApp && Crypto.isLegacyPin(op.pinHash)) throw RuleException("El PIN no es válido")
        val role = if (e.usesApp) e.role else old?.role ?: Roles.SELLER
        // No se puede dejar el negocio sin un administrador que entre.
        if (old != null && old.role == Roles.ADMIN && Hr.canEnter(old) && (!e.usesApp || role != Roles.ADMIN || !e.active) &&
            db.appUserQueries.selectAll().executeAsList().count { Hr.canEnter(it) && it.role == Roles.ADMIN } <= 1)
            throw RuleException("${old.name} es el único administrador que entra al programa: crea otro antes de quitarle la entrada")
        val id = if (old == null) {
            db.appUserQueries.insert(name, pin, role, if (e.active) 1 else 0, now)
            db.appUserQueries.lastId().executeAsOne().also { db.appUserQueries.setUsesApp(if (e.usesApp) 1 else 0, role, pin, it) }
        } else {
            db.appUserQueries.update(name, role, if (e.active) 1 else 0, old.id)
            db.appUserQueries.setUsesApp(if (e.usesApp) 1 else 0, role, pin, old.id)
            old.id
        }
        db.appUserQueries.setEmployee(
            name, e.phone.trim().take(20), (e.pay?.cedula?.let(::formatCedula) ?: old?.cedula ?: "").take(20), e.birthday.trim(), e.email.trim().lowercase().take(80),
            e.jobTitle.trim().take(40), e.workArea?.takeIf { it > 0 }, e.hiredAt, e.contract, e.emergencyName.trim().take(60), e.emergencyPhone.trim().take(20),
            e.photo.trim(), id,
        )
        e.pay?.let { p ->
            db.appUserQueries.setEmployeePay(
                p.salary, Math.round(p.salesPct * 100) / 100.0, p.payFreq, p.payMethod, p.bankName.trim().take(40), p.bankAccount.filter { it.isLetterOrDigit() || it == '-' }.take(30),
                p.nss.trim().take(15), p.afp.trim().take(30), p.ars.trim().take(30), id,
            )
            if (old != null && old.salary != p.salary && old.salary > 0 && p.salary > 0)
                event(this, id, Hr.EV_RAISE, (if (p.salary > old.salary) "Aumento a " else "Salario cambiado a ") + Money.format(p.salary, sym()), "antes ${Money.format(old.salary, sym())}", p.salary, now, op.by)
        }
        if (old == null) event(this, id, Hr.EV_HIRED, "Entró a trabajar" + if (e.jobTitle.isNotBlank()) " como ${e.jobTitle.trim()}" else "",
            listOfNotNull(Hr.contractLabel(e.contract), e.pay?.takeIf { it.salary > 0 }?.let { "salario ${Money.format(it.salary, sym())}" }, if (e.usesApp) "usa el programa" else "sin entrada al programa").joinToString(" · "),
            e.pay?.salary ?: 0, if (e.hiredAt > 0) e.hiredAt.coerceAtMost(now) else now, op.by)
        else {
            if ((old.usesApp == 1L) != e.usesApp) event(this, id, Hr.EV_STATUS, if (e.usesApp) "Ahora usa el programa (${Roles.label(role)})" else "Ya no entra al programa", "", 0, now, op.by)
            if ((old.active == 1L) != e.active) event(this, id, Hr.EV_STATUS, if (e.active) "Activado otra vez" else "Desactivado", "", 0, now, op.by)
            if (old.jobTitle.trim() != e.jobTitle.trim() && e.jobTitle.isNotBlank() && old.jobTitle.isNotBlank()) event(this, id, Hr.EV_CHANGE, "Cambió de cargo: ${e.jobTitle.trim()}", "antes ${old.jobTitle}", 0, now, op.by)
        }
        return id
    }

    private fun leaveRange(a: String, b: String): String {
        val x = LocalDate.parse(a); val y = LocalDate.parse(b)
        val m = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")
        return if (a == b) "${x.dayOfMonth} ${m[x.monthNumber - 1]}" else if (x.month == y.month) "${x.dayOfMonth} al ${y.dayOfMonth} ${m[y.monthNumber - 1]}"
        else "${x.dayOfMonth} ${m[x.monthNumber - 1]} al ${y.dayOfMonth} ${m[y.monthNumber - 1]}"
    }

    private fun daysText(days: Int, half: Boolean) = if (half) "medio día" else "$days día${if (days == 1) "" else "s"} laborable${if (days == 1) "" else "s"}"

    fun describe(r: Repository, op: Op.HrOp): Pair<String, String>? = with(r) {
        fun name(id: Long) = db.appUserQueries.selectById(id).executeAsOneOrNull()?.name ?: "#$id"
        when (op) {
            is Op.SaveEmployee -> (if (op.e.id == null) "Registró un empleado" else "Cambió la ficha de un empleado") to op.e.name.trim()
            is Op.SaveLeave -> (if (op.request) "Pidió ${Hr.leaveLabel(op.kind).lowercase()}" else "Dio ${Hr.leaveLabel(op.kind).lowercase()}") to "${name(op.userId)} · ${leaveRange(op.fromDay, op.toDay)}"
            is Op.DecideLeave -> db.payrollQueries.leaveById(op.id).executeAsOneOrNull()?.let { (if (op.approve) "Aprobó " else "No aprobó ") + Hr.leaveLabel(it.kind).lowercase() to "${name(it.userId)} · ${leaveRange(it.fromDay, it.toDay)}" }
            is Op.VoidLeave -> db.payrollQueries.leaveById(op.id).executeAsOneOrNull()?.let { "Quitó ${Hr.leaveLabel(it.kind).lowercase()}" to "${name(it.userId)} · ${leaveRange(it.fromDay, it.toDay)}" }
            is Op.GiveRaise -> "Dio un aumento" to "${name(op.userId)} · ${Money.format(op.salary, sym())}"
            is Op.RepayAdvance -> db.payrollQueries.advanceById(op.id).executeAsOneOrNull()?.let { "Recibió un pago de préstamo" to "${it.userName} · ${Money.format(op.amount, sym())}" }
            is Op.SaveOvertime -> if (op.voidId != null) "Quitó horas extras" to "#${op.voidId}" else "Anotó horas extras" to "${name(op.userId)} · ${Attendance.hours(op.minutes)} · ${op.day}"
            is Op.SaveHrDoc -> if (op.voidId != null) "Quitó un documento de un empleado" to "#${op.voidId}" else "Agregó un documento de un empleado" to "${name(op.userId)} · ${Hr.docLabel(op.kind)}"
            is Op.MarkPayslipSent -> null
            is Op.SetPunchPin, is Op.PrintCarnet, is Op.VoidPunch, is Op.SetPonchador -> Ponchador.describe(r, op)
        }
    }

    /** Permiso que pide cada operación (además de "Usuarios y permisos", que lo puede todo). */
    fun permissionFor(op: Op.HrOp): List<Permission>? = when (op) {
        is Op.SaveEmployee -> listOf(Permission.HR_STAFF, Permission.USERS)
        // Pedir: el empleado para sí mismo (lo revisa [deny]); dar uno ya aprobado, quien aprueba permisos.
        is Op.SaveLeave -> if (op.request) null else listOf(Permission.HR_LEAVE, Permission.USERS)
        is Op.DecideLeave, is Op.VoidLeave -> listOf(Permission.HR_LEAVE, Permission.USERS)
        is Op.GiveRaise, is Op.RepayAdvance, is Op.MarkPayslipSent -> listOf(Permission.HR_PAY, Permission.USERS)
        is Op.SaveOvertime, is Op.SaveHrDoc -> listOf(Permission.HR_STAFF, Permission.USERS)
        // Modo ponchador (60): el PIN de ponchar, el carnet, anular marcas y encender un ponchador.
        is Op.SetPunchPin, is Op.PrintCarnet, is Op.VoidPunch, is Op.SetPonchador -> Ponchador.permissionFor(op)
    }

    /** Lo que además revisa [OpRules.deny]. */
    fun deny(op: Op.HrOp, user: AppUser): String? {
        fun has(p: Permission) = OpRules.can(user, p) || OpRules.can(user, Permission.USERS)
        if (op is Op.SaveLeave && op.request && op.userId != user.id && !has(Permission.HR_LEAVE)) return "Cada quien pide sus propios permisos y vacaciones"
        if (op is Op.SaveEmployee) {
            if (op.e.pay != null && !has(Permission.HR_PAY)) return "No tienes permiso para ver ni cambiar salarios (${Permission.HR_PAY.title})"
            // Dar entrada al programa (rol y PIN) es de quien maneja los usuarios.
            if ((op.access || op.pinHash != null) && !OpRules.can(user, Permission.USERS)) return "Dar entrada al programa es de quien maneja ${Permission.USERS.title}"
        }
        return null
    }
}

// ================= Lo que usan las pantallas =================

val Repository.leavesFlow get() = db.payrollQueries.leaves().asFlow().mapToList(io)
val Repository.payrollsFlow get() = db.payrollQueries.payrollsAll().asFlow().mapToList(io)
fun Repository.hrEventsFlow(userId: Long) = db.hrQueries.eventsOf(userId).asFlow().mapToList(io)
val Repository.lastRaisesFlow get() = db.hrQueries.eventsAll().asFlow().mapToList(io)
fun Repository.docsFlow(userId: Long) = db.hrQueries.docsOf(userId).asFlow().mapToList(io)
fun Repository.overtimeFlow(userId: Long) = db.hrQueries.overtimeOf(userId).asFlow().mapToList(io)

// Las llamadas de las pantallas (cada una es una operación: va a la nube o al principal y se sincroniza).

suspend fun Repository.saveEmployee(e: EmployeeDraft, pin: String? = null): Long {
    val key = listOf("empleado", e, pin)
    val hash = pin?.takeIf { it.isNotBlank() }?.let { withContext(io) { Crypto.pinHash(it) } }
    // ¿Cambia la entrada al programa? (encenderla o apagarla, el rol o el PIN)
    val old = e.id?.let { id -> withContext(io) { db.appUserQueries.selectById(id).executeAsOneOrNull() } }
    val access = hash != null || if (old == null) e.usesApp else (old.usesApp == 1L) != e.usesApp || (e.usesApp && old.role != e.role)
    return runOp(Op.SaveEmployee(e, hash, userName, access), key).jsonPrimitive().long
}

suspend fun Repository.saveLeave(userId: Long, kind: String, from: LocalDate, to: LocalDate, days: Int, halfDay: Boolean, note: String, request: Boolean): Long =
    runOp(Op.SaveLeave(userId, kind, from.toString(), to.toString(), days, halfDay, note, request, userName)).jsonPrimitive().long

suspend fun Repository.decideLeave(id: Long, approve: Boolean, note: String = "") { runOp(Op.DecideLeave(id, approve, note, userName)) }
suspend fun Repository.voidLeave(id: Long) { runOp(Op.VoidLeave(id, userName)) }
suspend fun Repository.giveRaise(userId: Long, salary: Long, day: LocalDate, note: String) { runOp(Op.GiveRaise(userId, salary, day.toString(), note, userName)) }
suspend fun Repository.repayAdvance(id: Long, amount: Long, toCash: Boolean, bank: PayFrom?) { runOp(Op.RepayAdvance(id, amount, toCash, bank, deviceId, userName)) }
suspend fun Repository.saveOvertime(userId: Long, day: LocalDate, minutes: Int, note: String) { runOp(Op.SaveOvertime(userId, day.toString(), minutes, note, null, userName)) }
suspend fun Repository.voidOvertime(id: Long) { runOp(Op.SaveOvertime(0, "", 0, "", id, userName)) }
suspend fun Repository.saveHrDoc(userId: Long, kind: String, name: String, file: String) { runOp(Op.SaveHrDoc(userId, kind, name, file, null, userName)) }
suspend fun Repository.voidHrDoc(id: Long) { runOp(Op.SaveHrDoc(0, "", "", "", id, userName)) }
suspend fun Repository.markPayslipSent(userId: Long, from: Long, to: Long, via: String) { runOp(Op.MarkPayslipSent(userId, from, to, via, userName)) }
suspend fun Repository.giveLoan(userId: Long, amount: Long, installments: Int, note: String, fromCash: Boolean, bank: PayFrom? = null) {
    runOp(Op.GiveAdvance(userId, amount, installments, note, fromCash, deviceId, userName, bank, loan = true))
}

/** Un archivo del empleado (foto o PDF): se guarda con los documentos y se sube a la nube o al principal como las fotos. */
suspend fun Repository.importHrFile(temp: java.io.File, pdf: Boolean): String? {
    if (!pdf) return importImage(temp, "hd")
    val name = "hd_${Time.now()}_${(1000..9999).random()}.pdf"
    val dest = java.io.File(imagesDir, name)
    withContext(io) { temp.copyTo(dest, overwrite = true) }
    if (dest.length() > 8L * 1024 * 1024) { dest.delete(); throw RuleException("El archivo pesa demasiado (máximo 8 MB)") }
    val r = remote
    if (r != null && r.knownOffline) queuePhoto(name)
    else try { r?.uploadImage(name, dest) } catch (e: java.io.IOException) { if (e is com.vitrinapos.net.HttpStatusException) throw e; queuePhoto(name) }
    return name
}

/** El archivo de un documento: si no está en este equipo, se pide a la nube o al principal (no se baja a todos los equipos). */
suspend fun Repository.hrFile(name: String): java.io.File? {
    imageFile(name)?.let { return it }
    val bytes = remote?.downloadImage(name) ?: return null
    val f = java.io.File(imagesDir, java.io.File(name).name)
    withContext(io) { f.writeBytes(bytes) }
    return f
}

private fun JsonElement.jsonPrimitive() = this as JsonPrimitive
