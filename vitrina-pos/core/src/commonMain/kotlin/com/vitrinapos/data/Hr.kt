package com.vitrinapos.data

import com.vitrinapos.db.Advance
import com.vitrinapos.db.AppUser
import com.vitrinapos.db.Vacation
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.periodUntil
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

/**
 * Recursos Humanos (59): la ficha completa del empleado (también de quien no entra al programa), permisos y vacaciones,
 * préstamos, aumentos, documentos, horas extras y el volante de pago.
 *
 * Un empleado sin entrada al programa ([AppUser.usesApp] = 0) no tiene PIN: nunca sale en "¿Quién va a usar la app?", no
 * puede entrar (en este equipo, en la red del local ni en la nube) y no cuenta como usuario del plan; igual tiene
 * asistencia (la anota quien maneja Recursos Humanos), nómina, vacaciones y todo lo demás.
 */
object Hr {
    // Contrato
    const val FIXED = "FIJO"
    const val TEMPORARY = "TEMPORAL"
    const val PER_JOB = "POR_OBRA"
    val contracts = listOf(FIXED, TEMPORARY, PER_JOB)
    fun contractLabel(c: String) = when (c) { TEMPORARY -> "Temporal"; PER_JOB -> "Por obra"; else -> "Fijo" }

    // Cada cuánto se le paga (además de Bonus.FORTNIGHTLY y Bonus.MONTHLY).
    const val WEEKLY = "SEMANAL"
    val payFreqs = listOf(WEEKLY, Bonus.FORTNIGHTLY, Bonus.MONTHLY)
    fun payFreqLabel(f: String) = when (f) { WEEKLY -> "Semanal"; Bonus.MONTHLY -> "Mensual"; else -> "Quincenal" }

    // Cómo cobra
    const val CASH = "EFECTIVO"
    const val TRANSFER = "TRANSFERENCIA"

    // Permisos y vacaciones
    const val VACATION = "VACACIONES"
    const val SICK = "LICENCIA"
    const val PERSONAL = "PERSONAL"
    val leaveKinds = listOf(VACATION, SICK, PERSONAL)
    fun leaveLabel(k: String) = when (k) { SICK -> "Licencia médica"; PERSONAL -> "Permiso personal"; else -> "Vacaciones" }
    fun leaveShort(k: String) = when (k) { SICK -> "Licencia médica"; PERSONAL -> "Personal"; else -> "Vacaciones" }
    const val REQUESTED = "PEDIDO"
    const val APPROVED = "APROBADO"
    const val DENIED = "NEGADO"

    // Préstamos (los avances de siempre son AVANCE)
    const val ADVANCE = "AVANCE"
    const val LOAN = "PRESTAMO"

    // Historial
    const val EV_HIRED = "ENTRADA"
    const val EV_RAISE = "AUMENTO"
    const val EV_LEAVE = "PERMISO"
    const val EV_LOAN = "PRESTAMO"
    const val EV_REPAY = "ABONO"
    const val EV_STATUS = "ESTADO"
    const val EV_DOC = "DOCUMENTO"
    const val EV_PAYSLIP = "VOLANTE"
    const val EV_CHANGE = "CAMBIO"

    // Documentos
    const val DOC_ID = "CEDULA"
    const val DOC_CONTRACT = "CONTRATO"
    const val DOC_SICK = "LICENCIA"
    const val DOC_OTHER = "OTRO"
    val docKinds = listOf(DOC_ID, DOC_CONTRACT, DOC_SICK, DOC_OTHER)
    fun docLabel(k: String) = when (k) { DOC_ID -> "Cédula"; DOC_CONTRACT -> "Contrato"; DOC_SICK -> "Licencia médica"; else -> "Otro documento" }
    fun docIcon(k: String) = when (k) { DOC_ID -> "🪪"; DOC_CONTRACT -> "📄"; DOC_SICK -> "🩺"; else -> "📎" }

    /** Las AFP y ARS más comunes (se puede escribir otra). */
    val afps = listOf("Popular", "Reservas", "Crecer", "Siembra", "Romana", "JMMB-BDI")
    val arss = listOf("SeNaSa", "Humano", "Universal", "Mapfre Salud", "Futuro", "Monumental", "Yunén", "Reservas")

    /** Puede entrar al programa (en este equipo, la red del local y la nube). */
    fun canEnter(u: AppUser) = u.active == 1L && u.usesApp == 1L

    /** Los usuarios que entran con PIN. Sin ninguno, el negocio trabaja sin usuarios (todo permitido), como siempre. */
    fun loginUsers(all: List<AppUser>) = all.filter(::canEnter)

    /** "••• 4410" (los números de cuenta nunca se muestran completos). */
    fun mask(account: String): String {
        val d = account.filter { it.isLetterOrDigit() }
        if (d.isEmpty()) return ""
        return "••• " + d.takeLast(4)
    }

    /** "AP" para Ana Pérez. */
    fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { p -> (p.firstOrNull()?.take(1).orEmpty() + (p.getOrNull(1)?.take(1) ?: "")).uppercase() }

    /** Antigüedad corta: "8 meses", "1 año", "5 años" (vacío sin fecha de entrada). */
    fun seniority(hiredAt: Long, now: Long = Time.now()): String {
        if (hiredAt <= 0) return ""
        val p = Time.local(hiredAt).date.periodUntil(Time.local(now).date)
        val months = p.years * 12 + p.months
        return when {
            months < 1 -> "nuevo"
            months < 12 -> "$months\u00A0${if (months == 1) "mes" else "meses"}"
            else -> "${p.years}\u00A0${if (p.years == 1) "año" else "años"}"
        }
    }

    /** Antigüedad larga: "5 años y 2 meses". */
    fun seniorityLong(hiredAt: Long, now: Long = Time.now()): String {
        if (hiredAt <= 0) return ""
        val p = Time.local(hiredAt).date.periodUntil(Time.local(now).date)
        if (p.years < 1) return seniority(hiredAt, now)
        val y = "${p.years} ${if (p.years == 1) "año" else "años"}"
        return if (p.months > 0) "$y y ${p.months} ${if (p.months == 1) "mes" else "meses"}" else y
    }

    /** "hace 7 meses", "hace 2 años", "este mes". */
    fun ago(at: Long, now: Long = Time.now()): String {
        val p = Time.local(at).date.periodUntil(Time.local(now).date)
        val months = p.years * 12 + p.months
        return when {
            months < 1 -> "este mes"
            months < 12 -> "hace $months ${if (months == 1) "mes" else "meses"}"
            else -> "hace ${p.years} ${if (p.years == 1) "año" else "años"}"
        }
    }

    // ---------- Vacaciones ----------

    /** Lo que le toca y le queda: [entitled] días (14 al año, 18 desde 5 años), [taken] tomados desde su último aniversario. */
    data class VacationBalance(val entitled: Int, val taken: Int, val nextFrom: LocalDate?) {
        val left get() = (entitled - taken).coerceAtLeast(0)
    }

    /**
     * Ley de RD (Código de Trabajo, art. 177): 14 días laborables de vacaciones pagadas al cumplir un año, 18 a partir de
     * 5 años. Cuentan las vacaciones aprobadas desde el último aniversario. [nextFrom]: si todavía no le tocan, desde cuándo.
     */
    fun vacationBalance(hiredAt: Long, leaves: List<Vacation>, now: Long = Time.now()): VacationBalance {
        if (hiredAt <= 0) return VacationBalance(0, 0, null)
        val entitled = Payroll.vacationDays(hiredAt, now)
        if (entitled == 0) return VacationBalance(0, 0, Time.local(hiredAt).date.plus(DatePeriod(years = 1)))
        val since = Payroll.lastAnniversary(hiredAt, now).toString()
        val taken = leaves.filter { it.kind == VACATION && it.status == APPROVED && it.voided == 0L && it.fromDay >= since }.sumOf { it.days }.toInt()
        return VacationBalance(entitled, taken, null)
    }

    /** Días laborables de un permiso (los de su horario; sin horario, de lunes a sábado). */
    fun leaveDays(from: LocalDate, to: LocalDate, schedule: WorkSchedule) = Payroll.workDays(from, to, schedule)

    // ---------- Estado de hoy ----------

    enum class Tone { OK, WARN, DANGER, INFO, MUTED }

    /** La etiqueta de la tarjeta del empleado ("Trabajando", "Vacaciones"…) y lo de abajo ("vuelve el 18"). */
    data class Status(val label: String, val tone: Tone, val note: String, val leave: Vacation? = null)

    /** El permiso aprobado que tiene hoy (si tiene). */
    fun leaveOn(userId: Long, leaves: List<Vacation>, day: LocalDate): Vacation? {
        val d = day.toString()
        return leaves.firstOrNull { it.userId == userId && it.status == APPROVED && it.voided == 0L && it.fromDay <= d && it.toDay >= d }
    }

    fun status(u: AppUser, leaves: List<Vacation>, now: Long = Time.now()): Status {
        val today = Time.local(now).date
        if (u.active == 0L) return Status("Inactivo", Tone.MUTED, "")
        leaveOn(u.id, leaves, today)?.let { l ->
            val to = LocalDate.parse(l.toDay)
            return when (l.kind) {
                VACATION -> Status("Vacaciones", Tone.WARN, "vuelve el ${to.plus(DatePeriod(days = 1)).let { nextWorkDay(it, u) }.dayOfMonth}", l)
                SICK -> Status("Licencia médica", Tone.DANGER, "hasta el ${to.dayOfMonth}", l)
                else -> Status("Permiso", Tone.INFO, if (l.halfDay == 1L) "medio día" else if (l.fromDay == l.toDay) "hoy" else "hasta el ${to.dayOfMonth}", l)
            }
        }
        val s = WorkSchedule.parse(u.schedule)
        if (s.isSet && !s.works(today)) return Status("Libre hoy", Tone.MUTED, access(u))
        return Status("Trabajando", Tone.OK, access(u))
    }

    private fun nextWorkDay(d: LocalDate, u: AppUser): LocalDate {
        val s = WorkSchedule.parse(u.schedule)
        var x = d
        repeat(7) { if (if (s.isSet) s.works(x) else x.dayOfWeek.ordinal < 6) return x; x = x.plus(DatePeriod(days = 1)) }
        return d
    }

    fun access(u: AppUser) = if (u.usesApp == 1L) "🔑 Usa el programa" else "Sin entrada al programa"

    /** Cumpleaños este mes: (empleado, día). [birthday] es aaaa-mm-dd o mm-dd. */
    fun birthdayDay(u: AppUser): Pair<Int, Int>? {
        val p = u.birthday.trim().split('-').mapNotNull { it.toIntOrNull() }
        return when (p.size) { 3 -> p[1] to p[2]; 2 -> p[0] to p[1]; else -> null }?.takeIf { (m, d) -> m in 1..12 && d in 1..31 }
    }

    // ---------- Préstamos ----------

    /** La cuota de un préstamo o avance (redondeada hacia arriba): RD$ 9,000 en 6 cuotas = 1,500. */
    fun installmentOf(amount: Long, installments: Long) = (amount + installments - 1) / installments.coerceAtLeast(1)

    /** Cuántas cuotas ya pagó y cuántas le quedan. */
    fun paidInstallments(a: Advance): Int {
        val each = installmentOf(a.amount, a.installments)
        return if (each <= 0) 0 else (a.paidBack / each).toInt().coerceAtMost(a.installments.toInt())
    }
    fun leftInstallments(a: Advance): Int {
        val each = installmentOf(a.amount, a.installments)
        val left = (a.amount - a.paidBack).coerceAtLeast(0)
        return if (each <= 0 || left == 0L) 0 else ((left + each - 1) / each).toInt()
    }

    /** "Préstamo (cuota 2 de 6)" o "Avance" (la cuota que se descuenta en esta nómina). */
    fun partLabel(a: Advance): String =
        if (a.kind == LOAN) "Préstamo (cuota ${(paidInstallments(a) + 1).coerceAtMost(a.installments.toInt())} de ${a.installments})" else "Avance"

    // ---------- Horas extras ----------

    /**
     * Las horas extras se pagan con el recargo de Configuración (35 % por ley, art. 203 del Código de Trabajo: las horas
     * después de la jornada de 44 a la semana) sobre el salario por hora (mensual ÷ 23.83 días ÷ 8 horas).
     */
    fun overtimePay(monthlySalary: Long, minutes: Int, r: PayrollRates): Long =
        if (monthlySalary <= 0 || minutes <= 0) 0 else (Payroll.hourly(monthlySalary) * (1 + r.overtime / 100) * minutes / 60.0).roundToLong()

    // ---------- Períodos de pago ----------

    /** La semana (lunes a domingo) que contiene [ms]. */
    fun week(ms: Long): Pair<LocalDate, LocalDate> {
        val d = Time.local(ms).date
        val monday = d.plus(DatePeriod(days = -d.dayOfWeek.ordinal))
        return monday to monday.plus(DatePeriod(days = 6))
    }

    /** Es una nómina semanal (7 días). */
    fun isWeekly(from: Long, to: Long) = to - from in 6L * 86_400_000L..8L * 86_400_000L

    private val months = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")

    /** "1ra quincena de diciembre 2026", "Semana del 7 al 13 de diciembre 2026", "Diciembre 2026". */
    fun periodLabel(from: Long, to: Long): String {
        val a = Time.local(from).date
        val b = Time.local(to - 1).date
        return when {
            isWeekly(from, to) -> "Semana del ${a.dayOfMonth}" + (if (a.month != b.month) " de ${months[a.monthNumber - 1]}" else "") + " al ${b.dayOfMonth} de ${months[b.monthNumber - 1]} ${b.year}"
            a.dayOfMonth == 1 && b.dayOfMonth > 20 -> months[a.monthNumber - 1].replaceFirstChar { it.uppercase() } + " ${a.year}"
            a.dayOfMonth == 1 -> "1ra quincena de ${months[a.monthNumber - 1]} ${a.year}"
            a.dayOfMonth == 16 -> "2da quincena de ${months[a.monthNumber - 1]} ${a.year}"
            else -> "Del ${Time.date(from)} al ${Time.date(to - 1)}"
        }
    }

    // ---------- Volante de pago ----------

    /** El volante de un empleado en un período, como se muestra y como va en el PDF. */
    data class Payslip(
        val name: String, val job: String, val period: String,
        val income: List<Pair<String, Long>>, val deductions: List<Pair<String, Long>>,
        val gross: Long, val net: Long, val paidHow: String,
    )

    fun payslip(l: PayLine, from: Long, to: Long, r: PayrollRates, u: AppUser?, paid: Boolean, viaBank: String = ""): Payslip {
        val unit = when {
            isWeekly(from, to) -> "semana"
            Time.local(from).date.dayOfMonth == 1 && Time.local(to - 1).date.dayOfMonth > 20 -> "mes"
            l.monthlySalary > 0 && l.salary >= l.monthlySalary -> "mes"
            else -> "quincena"
        }
        fun pc(x: Double) = String.format(java.util.Locale.US, "%.2f", x) + " %"
        val income = buildList {
            add("Salario ($unit)" to l.salary)
            add("Horas extras (${(l.overtimeMin / 60.0).let { if (it % 1.0 == 0.0) it.toInt().toString() else String.format(java.util.Locale.US, "%.1f", it) }} h)" to l.overtime)
            add("Comisión" to l.commissions)
            if (l.bonus > 0) add((if (l.bonusNote.isNotBlank()) "Bono · ${l.bonusNote}" else "Bono") to l.bonus)
            if (l.tips > 0) add("Propinas" to l.tips)
        }
        val loans = l.advanceParts.filterKeys { (l.partLabels[it] ?: "").startsWith("Préstamo") }
        val advances = l.advanceParts.filterKeys { it !in loans.keys }.values.sum()
        val deductions = buildList {
            add("AFP (${pc(r.afpEmp)})" to l.afp)
            add("SFS (${pc(r.sfsEmp)})" to l.sfs)
            add("ISR" to l.isr)
            loans.forEach { (id, v) -> add((l.partLabels[id] ?: "Préstamo") to v) }
            if (loans.isEmpty()) add("Préstamo" to 0L)
            add("Avance" to advances)
            if (l.deductions > 0) add((if (l.deductionNote.isNotBlank()) "Descuento · ${l.deductionNote}" else "Otro descuento") to l.deductions)
        }
        val how = when {
            !paid -> "Borrador (todavía no se ha pagado)"
            u != null && u.payMethod == TRANSFER && u.bankAccount.isNotBlank() ->
                "Pagado por ${u.bankName.ifBlank { "transferencia" }} ••${u.bankAccount.filter { it.isLetterOrDigit() }.takeLast(4)}"
            viaBank.isNotBlank() -> "Pagado por $viaBank"
            else -> "Pagado en efectivo"
        }
        return Payslip(l.name, l.job, periodLabel(from, to), income, deductions, l.gross, l.net, how)
    }

    /** El volante como texto (para el correo y WhatsApp). */
    fun payslipText(p: Payslip, business: String, sym: String): String = buildString {
        appendLine("VOLANTE DE PAGO · $business")
        appendLine("${p.name}${if (p.job.isNotBlank()) " · ${p.job}" else ""}")
        appendLine(p.period)
        appendLine()
        appendLine("INGRESOS")
        p.income.forEach { (a, v) -> appendLine("  $a: ${Money.format(v, sym)}") }
        appendLine()
        appendLine("DESCUENTOS")
        p.deductions.forEach { (a, v) -> appendLine("  $a: −${Money.format(v, sym)}") }
        appendLine()
        appendLine("NETO A PAGAR: ${Money.format(p.net, sym)}")
        append(p.paidHow)
    }

    // ---------- Validar la ficha ----------

    fun problem(e: EmployeeDraft, now: Long = Time.now()): String? {
        fun digits(x: String) = x.count { it.isDigit() }
        val p = e.pay
        return when {
            e.name.isBlank() -> "Escribe el nombre completo"
            e.name.none { it.isLetter() } -> "Escribe el nombre de la persona, no números"
            e.phone.isNotBlank() && digits(e.phone) !in 7..15 -> "Revisa el teléfono"
            e.emergencyPhone.isNotBlank() && digits(e.emergencyPhone) !in 7..15 -> "Revisa el teléfono de emergencia"
            e.email.isNotBlank() && !Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s]+").matches(e.email.trim()) -> "Revisa el correo"
            e.birthday.isNotBlank() && runCatching { LocalDate.parse(e.birthday) }.getOrNull().let { it == null || it.year < 1900 || Time.startOfDay(it) > now } -> "Revisa la fecha de nacimiento"
            e.hiredAt < 0 || e.hiredAt > now + 366L * 86_400_000L -> "Revisa la fecha de entrada"
            e.contract !in contracts -> "Elige el contrato"
            e.photo.length > 80 || e.photo.any { !(it.isLetterOrDigit() || it in "_.-") } -> "La foto no es válida"
            p != null && p.cedula.isNotBlank() && digits(p.cedula) != 11 -> "La cédula tiene 11 números"
            p != null && p.salary !in 0..100_000_000L -> "Revisa el salario"
            p != null && p.salesPct !in 0.0..50.0 -> "La comisión por ventas va de 0 a 50 %"
            p != null && p.payFreq !in payFreqs -> "Elige cada cuánto se le paga"
            p != null && p.payMethod != CASH && p.payMethod != TRANSFER -> "Elige cómo cobra"
            p != null && p.payMethod == TRANSFER && p.bankAccount.isBlank() -> "Escribe su número de cuenta para la transferencia"
            p != null && p.bankAccount.isNotBlank() && p.bankAccount.count { it.isDigit() } !in 4..30 -> "Revisa el número de cuenta"
            p != null && p.nss.isNotBlank() && digits(p.nss) !in 5..15 -> "Revisa el NSS"
            e.usesApp && e.role !in Roles.all -> "Elige su rol en el programa"
            else -> null
        }
    }

    /** Lo que se necesita para pedir permisos y vacaciones desde su propia sesión. */
    fun needsNewPrincipal(op: Op) = op is Op.HrOp || (op is Op.GiveAdvance && op.loan)

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar Recursos Humanos"
}

/** La ficha del empleado (Nuevo empleado y Editar). [pay] null = no se cambian el salario ni los datos privados. */
@Serializable
data class EmployeeDraft(
    val id: Long? = null,
    val name: String,
    val phone: String = "",
    /** aaaa-mm-dd */
    val birthday: String = "",
    val email: String = "",
    val jobTitle: String = "",
    val workArea: Long? = null,
    val hiredAt: Long = 0,
    val contract: String = Hr.FIXED,
    val emergencyName: String = "",
    val emergencyPhone: String = "",
    val photo: String = "",
    val pay: EmployeePay? = null,
    /** Usa el programa (entra con su PIN). Apagado: no entra nunca y su PIN se borra. */
    val usesApp: Boolean = false,
    val role: String = Roles.SELLER,
    val active: Boolean = true,
)

/** Lo privado: salario, cómo cobra, su cuenta, cédula y seguridad social (solo quien ve los salarios). */
@Serializable
data class EmployeePay(
    val salary: Long = 0, val salesPct: Double = 0.0, val payFreq: String = Bonus.FORTNIGHTLY, val payMethod: String = Hr.CASH,
    val bankName: String = "", val bankAccount: String = "", val cedula: String = "", val nss: String = "", val afp: String = "", val ars: String = "",
)
