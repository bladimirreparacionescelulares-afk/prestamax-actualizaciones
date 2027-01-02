package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus

/**
 * Deudas sin venta (69): lo que te deben sin que haya una venta a crédito. Al agregarla se pregunta de dónde viene:
 *
 *  - **Me debía de antes** (del negocio): un fiado de antes de usar Vitrina. No sale dinero hoy. Cuenta en Por cobrar y en el
 *    balance ("Lo que te deben"). Lo que paga entra a la caja o al banco como un abono (no es una venta: sin ITBIS ni e-CF).
 *  - **Le presté dinero del negocio** (del negocio): el dinero sale hoy de la caja o de un banco. Lo que paga vuelve al negocio:
 *    el capital solo baja lo que te deben; el interés cuenta como **otros ingresos** (en la ganancia y en el cierre del año).
 *  - **Es personal, de mi dinero**: solo la ven los dueños (permiso [Permission.PERSONAL_DEBTS]). No entra en la caja, ni en
 *    Ventas, ni en los reportes, ni en la contabilidad, ni en el cierre del año, ni en el paquete del contador. Si un abono
 *    se cobra en la caja, queda apartado como dinero del dueño hasta que se saca ("Ya lo saqué").
 *
 * Aquí están las cuentas del interés y de las cuotas (sin base de datos, para probarlas solas) y lo que hace cada operación.
 */
object Debts {
    // De dónde viene.
    const val OLD = "ANTES"
    const val LOAN = "PRESTAMO"
    const val PERSONAL = "PERSONAL"
    val kinds = listOf(OLD, LOAN, PERSONAL)

    // Cómo se cuenta el interés (simple, sobre lo prestado).
    const val NONE = "NONE"
    const val MONTH = "MES"
    const val PER_CUOTA = "CUOTA"
    const val ONCE = "UNA"
    val rateModes = listOf(MONTH, PER_CUOTA, ONCE)

    // Cómo te va a pagar.
    const val FREE = "CUANDO_PUEDA"
    const val CUOTAS = "CUOTAS"
    const val ON_DATE = "FECHA"
    val plans = listOf(FREE, CUOTAS, ON_DATE)

    // Cada cuánto.
    const val DAILY = "D"
    const val WEEKLY = "S"
    const val BIWEEKLY = "Q"
    const val MONTHLY = "M"
    val freqs = listOf(DAILY, WEEKLY, BIWEEKLY, MONTHLY)

    // Estado.
    const val OPEN = "ABIERTA"
    const val PAID = "PAGADA"
    const val FORGIVEN = "PERDONADA"
    const val DELETED = "BORRADA"

    // Dónde se recibió un abono personal (los del negocio usan las formas de pago de siempre).
    const val HAND = "MANO"
    const val ACCOUNT = "CUENTA"
    const val DRAWER = "CAJA"
    val personalMethods = listOf(HAND, ACCOUNT, DRAWER)
    val businessMethods = listOf(PaymentMethods.CASH, PaymentMethods.CARD, PaymentMethods.TRANSFER)

    // De dónde sale un préstamo del negocio.
    const val FROM_CASH = "CASH"
    const val FROM_BANK = "BANK"

    /** ¿Por qué te debe? (deuda personal). */
    val reasons = listOf("Le presté", "Me debía de antes", "Le vendí algo mío", "Otro")
    /** ¿Por qué te debe? (deuda de antes del negocio). El préstamo del negocio no lo pregunta: es un préstamo. */
    val businessReasons = listOf("Fiado de antes", "Le presté", "Le vendí algo", "Otro")
    /** "Otro": se escribe el porqué ([OTHER_MAX] letras como mucho) y eso es lo que se guarda como el motivo. */
    const val OTHER = "Otro"
    const val OTHER_MAX = 60

    /** Las opciones de "¿Por qué te debe?" según de dónde viene (vacío: no se pregunta). */
    fun reasonsFor(kind: String): List<String> = when (kind) { PERSONAL -> reasons; OLD -> businessReasons; else -> emptyList() }

    /** El dibujito de cada motivo (también el de "Otro" escrito a mano). */
    fun reasonIcon(r: String): String = when (r) {
        "Fiado de antes" -> "🛍️"; "Le presté" -> "💵"; "Le vendí algo", "Le vendí algo mío" -> "📦"; "Me debía de antes" -> "🗓️"; else -> "✏️"
    }

    /** El motivo que se guarda: el elegido, o lo escrito si eligió "Otro" (null si eligió "Otro" y no escribió nada). */
    fun reasonToSave(chosen: String, other: String): String? =
        if (chosen == OTHER) other.trim().replace(Regex("\\s+"), " ").take(OTHER_MAX).ifBlank { null } else chosen

    /** Lo guardado es algo escrito a mano ("Otro"), no una de las opciones. */
    fun isWrittenReason(kind: String, saved: String): Boolean = saved.isNotBlank() && saved !in reasonsFor(kind)

    /** Lo que sale en la etiqueta de la lista y en la ficha: el motivo (o lo escrito en "Otro"), "Préstamo" o "Personal". */
    fun reasonLabel(kind: String, saved: String): String = when (kind) {
        LOAN -> "Préstamo"
        OLD -> saved.ifBlank { "Fiado de antes" }
        else -> saved.ifBlank { "Personal" }
    }

    const val MAX_CUOTAS = 520
    /** La referencia del retiro "Ya lo saqué" en la caja: no es gasto, ni retiro del dueño, ni salida del negocio. */
    const val OWNER_CASH = "ownerCash"
    /** La salida de la caja de un préstamo del negocio (y su anulación). */
    const val LOAN_CASH = "debtLoan"
    /** Los gastos de las cuentas del negocio que se perdonaron (lo prestado o fiado que no se va a cobrar). */
    const val FORGIVEN_CATEGORY = "Cuentas que no se cobraron"
    /** Fuente de ese gasto en la contabilidad. */
    const val ACCOUNTING_SOURCE = "debt"

    fun isPersonal(kind: String) = kind == PERSONAL

    fun kindLabel(k: String) = when (k) { OLD -> "Me debía de antes"; LOAN -> "Préstamo del negocio"; else -> "Personal" }
    /** La etiqueta de color: "Del negocio" o "Personal · solo tú". */
    fun tag(k: String) = if (k == PERSONAL) "Personal · solo tú" else "Del negocio"
    fun freqLabel(f: String) = when (f) { DAILY -> "Diarias"; WEEKLY -> "Semanales"; BIWEEKLY -> "Quincenales"; else -> "Mensuales" }
    fun freqOne(f: String) = when (f) { DAILY -> "diaria"; WEEKLY -> "semanal"; BIWEEKLY -> "quincenal"; else -> "mensual" }
    fun freqMany(f: String) = freqLabel(f).lowercase()
    fun modeLabel(m: String) = when (m) { MONTH -> "Al mes"; PER_CUOTA -> "Por cada cuota"; ONCE -> "Una sola vez sobre el total"; else -> "Sin interés" }
    fun planLabel(p: String) = when (p) { CUOTAS -> "En cuotas"; ON_DATE -> "Todo en una fecha"; else -> "Cuando pueda" }
    fun methodLabel(m: String) = when (m) { HAND -> "en su mano"; ACCOUNT -> "en tu cuenta"; DRAWER -> "cobrado en la caja"; else -> m }

    /** "10 %", "7.5 %". */
    fun pct(rate: Double): String = (if (rate == Math.floor(rate)) rate.toLong().toString() else rate.toString().trimEnd('0').trimEnd('.')) + " %"

    /** "10 % al mes", "5 % por cuota", "20 % una vez", o "" sin interés. */
    fun rateText(rate: Double, mode: String): String = if (mode == NONE || rate <= 0) "" else pct(rate) + when (mode) {
        MONTH -> " al mes"; PER_CUOTA -> " por cuota"; else -> " una vez"
    }

    // ---------------- Interés y cuotas ----------------

    /** Lo acordado: cuánto, el interés y el plan de pago. [first]: la primera cuota (o la fecha, con "Todo en una fecha"). */
    data class Terms(
        val principal: Long,
        val rate: Double = 0.0,
        val rateMode: String = NONE,
        val plan: String = FREE,
        val count: Int = 1,
        val freq: String = MONTHLY,
        val first: LocalDate? = null,
        /** El valor de cada cuota escrito a mano (null = el que calcula Vitrina). */
        val installment: Long? = null,
        val since: LocalDate,
    )

    data class Cuota(val n: Int, val due: LocalDate, val amount: Long)

    /** El resultado: el interés de todo el plan, el total a cobrar, los meses que se cobraron y las cuotas (o el error). */
    data class Calc(val interest: Long, val total: Long, val months: Int, val cuotas: List<Cuota>, val error: String? = null) {
        val last get() = cuotas.lastOrNull()?.due
        val each get() = cuotas.firstOrNull()?.amount ?: 0L
        /** Todas las cuotas iguales (si no, la última es distinta). */
        val even get() = cuotas.map { it.amount }.distinct().size <= 1
    }

    /** Días de cada cuota (para la cuenta de los meses). */
    fun periodDays(freq: String) = when (freq) { DAILY -> 1; WEEKLY -> 7; BIWEEKLY -> 15; else -> 30 }

    /** La fecha de la cuota [i] (0 = la primera): cada día, cada semana, cada 15 días o el mismo día de cada mes. */
    fun dueDate(first: LocalDate, freq: String, i: Int): LocalDate = when (freq) {
        DAILY -> first.plus(DatePeriod(days = i))
        WEEKLY -> first.plus(DatePeriod(days = 7 * i))
        BIWEEKLY -> first.plus(DatePeriod(days = 15 * i))
        else -> first.plus(DatePeriod(months = i))
    }

    /** La primera cuota que se sugiere: una vuelta después de [since]. */
    fun suggestedFirst(since: LocalDate, freq: String): LocalDate = dueDate(since, freq, 1)

    /**
     * Los meses que dura el plan (para el interés "al mes"): en cuotas mensuales, las cuotas; si no, los días del plan
     * (13 semanales = 91 días) entre 30, redondeado (3 meses). Al menos 1.
     */
    fun monthsFor(count: Int, freq: String): Int =
        if (freq == MONTHLY) count.coerceAtLeast(1) else Math.round(count * periodDays(freq) / 30.0).toInt().coerceAtLeast(1)

    /** Los meses hasta una fecha (para "Todo en una fecha"): los días entre 30, redondeado. Al menos 1. */
    fun monthsBetween(since: LocalDate, due: LocalDate): Int = Math.round(since.daysUntil(due) / 30.0).toInt().coerceAtLeast(1)

    /** Un por ciento de un monto, redondeado al centavo. */
    private fun part(amount: Long, rate: Double, times: Int): Long = Math.round(amount * rate / 100.0 * times)

    fun calc(t: Terms): Calc {
        if (t.principal <= 0) return Calc(0, 0, 0, emptyList(), "Escribe cuánto te debe")
        if (t.principal > 100_000_000_000L) return Calc(0, 0, 0, emptyList(), "Revisa el monto")
        val mode = if (t.rate <= 0) NONE else t.rateMode
        if (t.rate < 0 || t.rate > 100) return Calc(0, 0, 0, emptyList(), "Revisa el interés (de 0 a 100 %)")
        if (mode !in listOf(NONE, MONTH, PER_CUOTA, ONCE)) return Calc(0, 0, 0, emptyList(), "Elige cómo se cuenta el interés")
        when (t.plan) {
            FREE -> {
                // Sin fechas no hay meses ni cuotas: el interés, si lo hay, va una sola vez.
                if (mode == MONTH || mode == PER_CUOTA) return Calc(0, 0, 0, emptyList(), "Con «Cuando pueda» el interés va una sola vez sobre el total")
                val interest = if (mode == ONCE) part(t.principal, t.rate, 1) else 0L
                return Calc(interest, t.principal + interest, 0, emptyList())
            }
            ON_DATE -> {
                val due = t.first ?: return Calc(0, 0, 0, emptyList(), "Elige la fecha en que te paga")
                if (due < t.since) return Calc(0, 0, 0, emptyList(), "La fecha de pago es antes de la deuda")
                val months = if (mode == MONTH) monthsBetween(t.since, due) else 0
                val interest = when (mode) { MONTH -> part(t.principal, t.rate, months); PER_CUOTA, ONCE -> part(t.principal, t.rate, 1); else -> 0L }
                val total = t.principal + interest
                return Calc(interest, total, months, listOf(Cuota(1, due, total)))
            }
            CUOTAS -> {
                if (t.count !in 1..MAX_CUOTAS) return Calc(0, 0, 0, emptyList(), "Las cuotas van de 1 a $MAX_CUOTAS")
                if (t.freq !in freqs) return Calc(0, 0, 0, emptyList(), "Elige cada cuánto paga")
                val first = t.first ?: return Calc(0, 0, 0, emptyList(), "Elige la fecha de la primera cuota")
                if (first < t.since) return Calc(0, 0, 0, emptyList(), "La primera cuota es antes de la deuda")
                val months = if (mode == MONTH) monthsFor(t.count, t.freq) else 0
                val interest = when (mode) { MONTH -> part(t.principal, t.rate, months); PER_CUOTA -> part(t.principal, t.rate, t.count); ONCE -> part(t.principal, t.rate, 1); else -> 0L }
                val total = t.principal + interest
                val (cuotas, error) = schedule(total, t.count, t.freq, first, t.installment)
                return Calc(interest, total, months, cuotas, error)
            }
            else -> return Calc(0, 0, 0, emptyList(), "Elige cómo te va a pagar")
        }
    }

    /**
     * Reparte [total] en [count] cuotas desde [first]. Cada cuota va en pesos redondos (sin centavos) y la última se queda con
     * la diferencia. Con [installment] (escrito a mano) todas valen eso y la última lo que falta.
     */
    fun schedule(total: Long, count: Int, freq: String, first: LocalDate, installment: Long? = null): Pair<List<Cuota>, String?> {
        if (count == 1) return listOf(Cuota(1, first, total)) to null
        val each = if (installment != null) {
            if (installment <= 0) return emptyList<Cuota>() to "Escribe el valor de cada cuota"
            installment
        } else {
            val round = Math.round(total.toDouble() / count / 100.0) * 100
            if (round > 0 && round * (count - 1) < total) round else total / count
        }
        val last = total - each * (count - 1)
        if (last <= 0) return emptyList<Cuota>() to "Con cuotas de ${Money.format(each, "RD$")} se termina antes: baja el valor o las cuotas"
        return (0 until count).map { i -> Cuota(i + 1, dueDate(first, freq, i), if (i == count - 1) last else each) } to null
    }

    /** "2026-11-09:150000;2026-11-16:150000". */
    fun encode(cuotas: List<Cuota>): String = cuotas.joinToString(";") { "${it.due}:${it.amount}" }

    fun decode(s: String): List<Cuota> = s.split(';').filter { it.isNotBlank() }.mapIndexedNotNull { i, p ->
        val (d, a) = p.split(':').takeIf { it.size == 2 } ?: return@mapIndexedNotNull null
        val due = runCatching { LocalDate.parse(d.trim()) }.getOrNull() ?: return@mapIndexedNotNull null
        Cuota(i + 1, due, a.trim().toLongOrNull() ?: return@mapIndexedNotNull null)
    }

    // ---------------- Lo pagado: de la cuota más vieja a la más nueva ----------------

    enum class Status { PAID, NEXT, LATE, PENDING }

    /** Una cuota con lo que ya se le pagó y cómo está. */
    data class CuotaState(val c: Cuota, val paid: Long, val status: Status) {
        val left get() = c.amount - paid
    }

    /** Lo pagado ([paid], desde que empezó el plan de ahora) se aplica a las cuotas de la más vieja a la más nueva. */
    fun states(cuotas: List<Cuota>, paid: Long, today: LocalDate): List<CuotaState> {
        var rest = paid.coerceAtLeast(0)
        var nextGiven = false
        return cuotas.map { c ->
            val covered = minOf(rest, c.amount)
            rest -= covered
            val st = when {
                covered >= c.amount -> Status.PAID
                c.due < today -> Status.LATE
                !nextGiven -> { nextGiven = true; Status.NEXT }
                else -> Status.PENDING
            }
            if (st == Status.LATE) nextGiven = true
            CuotaState(c, covered, st)
        }
    }

    /**
     * De un abono, lo que es interés y lo que es capital: en proporción a lo que se debe (un abono de la mitad lleva la mitad
     * del interés). El abono que salda la deuda se lleva el interés que falta (así cuadra al centavo).
     */
    fun split(amount: Long, balance: Long, interest: Long, total: Long, interestPaid: Long): Pair<Long, Long> {
        val left = (interest - interestPaid).coerceAtLeast(0)
        val i = if (amount >= balance) left
            else if (total <= 0) 0L
            else Math.round(amount.toDouble() * interest / total).coerceIn(0, minOf(left, amount))
        return i to (amount - i)
    }

    // ---------------- Historial ----------------

    /** Una línea más del historial ("hora\ttexto"). */
    fun addEvent(events: String, at: Long, text: String): String =
        (events.lines().filter { it.isNotBlank() } + "$at\t${text.replace('\n', ' ').replace('\t', ' ').take(300)}").takeLast(200).joinToString("\n")

    /** Cuándo se perdonó (por su historial). */
    fun forgivenAt(events: String): Long? = events(events).lastOrNull { it.second.startsWith("Perdonó") }?.first

    fun events(s: String): List<Pair<Long, String>> = s.lines().mapNotNull { l ->
        val i = l.indexOf('\t'); if (i <= 0) null else (l.substring(0, i).toLongOrNull() ?: return@mapNotNull null) to l.substring(i + 1)
    }

    // ---------------- Textos ----------------

    /** "13 cuotas semanales de RD$1,500" (o "… y la última de RD$1,450"). */
    fun cuotasText(cuotas: List<Cuota>, freq: String, sym: String): String {
        if (cuotas.isEmpty()) return ""
        if (cuotas.size == 1) return "Un solo pago de ${Money.whole(cuotas[0].amount, sym)} el ${RepairDeposits.dmy(cuotas[0].due)}"
        val each = cuotas.first().amount
        val last = cuotas.last().amount
        return "${cuotas.size} cuotas ${freqMany(freq)} de ${Money.whole(each, sym)}" + if (last != each) " (la última de ${Money.whole(last, sym)})" else ""
    }

    /** "Interés (10 % al mes · 3 meses)". */
    fun interestLabel(rate: Double, mode: String, months: Int, count: Int): String = when (mode) {
        MONTH -> "Interés (${pct(rate)} al mes · $months ${if (months == 1) "mes" else "meses"})"
        PER_CUOTA -> "Interés (${pct(rate)} por cuota · $count ${if (count == 1) "cuota" else "cuotas"})"
        ONCE -> "Interés (${pct(rate)} una sola vez)"
        else -> "Sin interés"
    }

    /** El mensaje de "Recordarle" por WhatsApp. */
    fun reminderText(name: String, business: String, balance: Long, next: CuotaState?, sym: String, personal: Boolean): String {
        val hi = name.substringBefore(' ').ifBlank { name }
        val who = if (personal) "" else " con $business"
        return "Hola $hi, te recuerdo que tienes un saldo pendiente$who de ${Money.format(balance, sym)}." +
            (next?.let { " Tu próxima cuota es de ${Money.format(it.left, sym)} el ${RepairDeposits.dmy(it.c.due)}" + (if (it.status == Status.LATE) " (ya está vencida)." else ".") } ?: "") +
            " ¡Gracias!"
    }

    /** El recibo de un abono por WhatsApp ("Recibo de abono · no es factura"). */
    fun receiptText(name: String, business: String, amount: Long, balance: Long, at: Long, number: Long, sym: String): String =
        "Recibo de abono · no es factura\n${business}\nRecibo #${number.toString().padStart(4, '0')} · ${Time.dateTime(at)}\n" +
            "Recibimos de $name: ${Money.format(amount, sym)}\n" + (if (balance <= 0) "¡Deuda saldada! Gracias." else "Queda debiendo: ${Money.format(balance, sym)}")

    // ---------------- Red del local ----------------

    fun needsNewPrincipal(op: Op): Boolean = op is Op.DebtOp

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para anotar deudas sin venta y sus abonos"

    // ---------------- Permisos ----------------

    /** Lo personal, con su permiso; lo del negocio: anotarla quien vende a crédito, cobrarla quien cobra abonos. */
    fun permissionFor(op: Op.DebtOp): List<Permission> = when {
        op is Op.TakeOwnerCash -> listOf(Permission.CASH)
        op.personal -> listOf(Permission.PERSONAL_DEBTS)
        op is Op.SaveDebt || op is Op.RescheduleDebt || op is Op.SignDebt -> listOf(Permission.SELL_CREDIT)
        op is Op.PayDebt -> listOf(Permission.COLLECT)
        else -> listOf(Permission.VOID_SALES) // anular un abono, perdonar o borrar una deuda del negocio
    }

    /** Lo que además hace falta: un préstamo que sale de la caja, quien maneja la caja. */
    fun deny(op: Op.DebtOp, can: (Permission) -> Boolean): String? {
        if (op is Op.SaveDebt && op.kind == LOAN && op.source == FROM_CASH && !can(Permission.CASH)) return "No tienes permiso para sacar dinero de la caja (${Permission.CASH.title})"
        return null
    }

    fun bankOf(op: Op.DebtOp): PayFrom? = (op as? Op.SaveDebt)?.bank

    // ---------------- Aplicar ----------------

    internal fun apply(r: Repository, op: Op.DebtOp, now: Long): kotlinx.serialization.json.JsonElement = with(r) {
        when (op) {
            is Op.SaveDebt -> kotlinx.serialization.json.JsonPrimitive(saveDebtLocal(op, now))
            is Op.PayDebt -> kotlinx.serialization.json.JsonPrimitive(payDebtLocal(op, now))
            is Op.VoidDebtPayment -> { voidDebtPayLocal(op, now); kotlinx.serialization.json.JsonNull }
            is Op.RescheduleDebt -> { rescheduleDebtLocal(op, now); kotlinx.serialization.json.JsonNull }
            is Op.ForgiveDebt -> { forgiveDebtLocal(op, now); kotlinx.serialization.json.JsonNull }
            is Op.DeleteDebt -> { deleteDebtLocal(op, now); kotlinx.serialization.json.JsonNull }
            is Op.SignDebt -> { signDebtLocal(op, now); kotlinx.serialization.json.JsonNull }
            is Op.TakeOwnerCash -> kotlinx.serialization.json.JsonPrimitive(takeOwnerCashLocal(op, now))
        }
    }

    /** La actividad: lo personal sale sin nombre ni monto (lo puede ver quien revisa la actividad). */
    internal fun describe(r: Repository, op: Op.DebtOp): Pair<String, String>? = with(r) {
        val sym = currentSettings().currencySymbol
        fun d(id: Long) = db.debtQueries.byId(id).executeAsOneOrNull()
        if (op.personal) return PERSONAL_ACTION to when (op) {
            is Op.SaveDebt -> "Anotó una deuda personal"
            is Op.PayDebt -> "Anotó un abono personal"
            is Op.VoidDebtPayment -> "Anuló un abono personal"
            is Op.RescheduleDebt -> "Reprogramó una deuda personal"
            is Op.ForgiveDebt -> "Perdonó lo que faltaba de una deuda personal"
            is Op.DeleteDebt -> "Borró una deuda personal"
            is Op.SignDebt -> "Firmó el acuerdo de una deuda personal"
            is Op.TakeOwnerCash -> "Sacó el dinero del dueño de la caja"
        }
        when (op) {
            is Op.SaveDebt -> (if (op.kind == LOAN) "Prestó dinero del negocio" else "Anotó una deuda de antes") to "${op.clientName.trim()} · ${Money.format(op.principal, sym)}"
            is Op.PayDebt -> d(op.debtId)?.let { "Recibió un abono de una deuda" to "${it.clientName} · ${Money.format(op.amount, sym)} · ${op.method}" }
            is Op.VoidDebtPayment -> db.debtQueries.payById(op.id).executeAsOneOrNull()?.let { p -> "Anuló un abono de una deuda" to "${d(p.debtId)?.clientName.orEmpty()} · ${Money.format(p.amount, sym)} · ${op.reason.trim()}" }
            is Op.RescheduleDebt -> d(op.debtId)?.let { "Reprogramó una deuda" to it.clientName }
            is Op.ForgiveDebt -> d(op.debtId)?.let { "Perdonó lo que faltaba de una deuda" to "${it.clientName} · ${Money.format(it.balance, sym)} · ${op.reason.trim()}" }
            is Op.DeleteDebt -> d(op.debtId)?.let { "Borró una deuda" to "${it.clientName} · ${Money.format(it.principal, sym)}" }
            is Op.SignDebt -> d(op.debtId)?.let { "Firmó el acuerdo de una deuda" to it.clientName }
            is Op.TakeOwnerCash -> PERSONAL_ACTION to "Sacó el dinero del dueño de la caja"
        }
    }

    /** La acción de la actividad de lo personal (la pantalla de actividad la esconde a quien no tiene el permiso). */
    const val PERSONAL_ACTION = "🔒 Cuentas personales"

    // ---------------- Para las pantallas ----------------

    /** Una deuda con sus abonos, sus cuotas y cómo va. */
    class Row(val d: com.vitrinapos.db.Debt, val pays: List<com.vitrinapos.db.DebtPayment>, today: LocalDate) {
        val ok get() = pays.filter { it.status == Banks.OK }
        val paid get() = ok.sumOf { it.amount }
        val interestPaid get() = ok.sumOf { it.interest }
        val personal get() = d.kind == PERSONAL
        val cuotas = decode(d.cuotas)
        val states = states(cuotas, paid - d.planFrom, today)
        val next get() = states.firstOrNull { it.status != Status.PAID }
        val open get() = d.status == OPEN && d.balance > 0
        /** Días de atraso de la cuota más vieja sin pagar (0 si va al día). */
        val lateDays: Long = if (!open) 0 else states.firstOrNull { it.status == Status.LATE }?.c?.due?.daysUntil(today)?.toLong() ?: 0L
        val since get() = runCatching { LocalDate.parse(d.sinceOn) }.getOrNull()
        val progress get() = if (d.total <= 0) 0f else (paid.toFloat() / d.total).coerceIn(0f, 1f)
    }

    /** "Préstamo personal · 3 cuotas · próxima 02/01". */
    fun summaryLine(row: Row): String {
        val d = row.d
        val what = if (d.kind == LOAN) kindLabel(d.kind) else reasonLabel(d.kind, d.reason)
        val plan = when {
            d.status == PAID -> "pagada"
            d.status == FORGIVEN -> "perdonada"
            d.plan == CUOTAS -> "${row.cuotas.size} cuotas" + (row.next?.let { " · próxima ${RepairDeposits.short(it.c.due)}" } ?: "")
            d.plan == ON_DATE -> row.cuotas.firstOrNull()?.let { "vence ${RepairDeposits.short(it.due)}" } ?: "en una fecha"
            else -> "cuando pueda"
        }
        return "$what · $plan"
    }
}
