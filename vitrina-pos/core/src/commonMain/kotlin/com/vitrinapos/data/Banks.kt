package com.vitrinapos.data

import kotlinx.serialization.Serializable

/**
 * Caja y bancos (Fase 2): de qué banco sale un pago (a un suplidor, un gasto, la nómina…), con su forma
 * (Transferencia, Cheque o Débito) y la referencia o el número de cheque. Sin esto, el pago sale de la caja como siempre.
 */
@Serializable
data class PayFrom(val accountId: Long, val method: String = Banks.FORM_TRANSFER, val ref: String = "")

/**
 * Una forma de pago dentro de un cobro (pago combinado): cuánto cubre, lo que se recibió en efectivo, a qué cuenta
 * llegó una transferencia y su referencia. También sirve para un reembolso repartido entre varias formas.
 */
@Serializable
data class PayPart(
    val method: String,
    val amount: Long,
    /** Efectivo: lo que dio el cliente (el vuelto sale de aquí). 0 = exacto. */
    val received: Long = 0,
    /** Transferencia: la cuenta del negocio a donde llegó (null = la predeterminada). */
    val accountId: Long? = null,
    /** Transferencia: número de referencia o de confirmación del banco. */
    val ref: String = "",
)

/**
 * Caja y bancos (Fase 1): las cuentas del negocio y lo que entra y sale de cada una.
 *
 * - Efectivo: entra a la caja del equipo (sigue con sus turnos, apertura y cierre).
 * - Transferencia: entra a la cuenta de banco que se eligió al cobrar y queda "por confirmar" hasta que alguien
 *   revisa que llegó (Confirmar) o que no llegó (No llegó).
 * - Tarjeta y cobros en línea: van a "Tarjetas por depositar" (el banco los liquida en 1 o 2 días).
 * - Depositar efectivo: sale de la caja y entra a un banco, con su boleta.
 */
object Banks {
    /** La caja de un equipo: no es una fila, se arma con sus turnos (para las pantallas). */
    const val CASH = "CAJA"
    const val BANK = "BANCO"
    const val CARDS = "TARJETAS"

    const val CHECKING = "Corriente"
    const val SAVINGS = "Ahorros"

    // Estado de un movimiento (y de la forma de pago de una venta).
    const val OK = "OK"
    const val PENDING = "POR_CONFIRMAR"
    const val CONFIRMED = "CONFIRMADA"
    const val MISSING = "NO_LLEGO"
    const val RESOLVED = "RESUELTA"
    const val VOID = "ANULADO"
    /** Depósito de las tarjetas que se pasó con "Mover entre cuentas" (sin comisión): no cuenta como gasto. */
    const val MOVED = "MOVIDO"

    // De dónde sale cada movimiento.
    const val SALE = "VENTA"
    const val CREDIT = "ABONO"
    const val DEPOSIT = "DEPOSITO"
    const val MOVE = "MOVIMIENTO"
    const val REFUND = "REEMBOLSO"
    const val ONLINE = "PAGO_LINEA"

    // Fase 2: lo que sale de un banco (o entra sin ser venta).
    /** Pago a un suplidor o a una cuenta por pagar. */
    const val PAY = "PAGO"
    const val EXPENSE = "GASTO"
    const val INCOME = "ENTRADA"
    /** Nómina, avances, comisiones, regalía, liquidaciones y TSS. */
    const val PAYROLL = "NOMINA"
    /** Efectivo que se saca del banco para la caja. */
    const val WITHDRAW = "RETIRO"
    /** El procesador depositó lo cobrado con tarjeta (sale de "Tarjetas por depositar" y entra al banco). */
    const val SETTLE = "LIQUIDACION"
    /** Comisión, ITBIS de la comisión y retención que se quedó el procesador. */
    const val FEE = "COMISION"
    /** Cierre del año: lo que el dueño sacó para él y la cuota de un préstamo del negocio. */
    const val DRAW = "RETIRO_DUENO"
    const val LOAN = "PRESTAMO"
    /** Deudas sin venta: el dinero del negocio que se le prestó a un cliente (sale del banco; vuelve con sus abonos). */
    const val LENT = "PRESTAMO_DADO"

    // Formas de pagar desde un banco.
    const val FORM_TRANSFER = "Transferencia"
    const val FORM_CHECK = "Cheque"
    const val FORM_DEBIT = "Débito"
    val forms = listOf(FORM_TRANSFER, FORM_CHECK, FORM_DEBIT)

    /** Categoría de gasto de lo que cobra el procesador de tarjetas. */
    const val CARD_FEES = "Comisiones de tarjetas"
    /** ITBIS de la comisión del procesador (18 %). */
    const val FEE_TAX_PCT = 18.0
    /** Comisión de Azul por defecto (se cambia y se guarda en la cuenta de tarjetas). */
    const val DEFAULT_FEE_PCT = 3.5

    /** Movimientos que no son entrada ni salida del negocio: dinero que pasa de una cuenta propia a otra. */
    val internal = setOf(MOVE, DEPOSIT, WITHDRAW, SETTLE)

    /** Formas que se pueden combinar en un cobro. */
    val combinable = listOf(PaymentMethods.CASH, PaymentMethods.CARD, PaymentMethods.TRANSFER, PaymentMethods.CREDIT)

    fun kindLabel(k: String) = when (k) {
        SALE -> "Venta"; CREDIT -> "Abono"; DEPOSIT -> "Depósito de caja"; MOVE -> "Movimiento entre cuentas"; REFUND -> "Reembolso"
        ONLINE -> "Cobro en línea"; PAY -> "Pago a suplidor"; EXPENSE -> "Gasto"; INCOME -> "Entrada"; PAYROLL -> "Nómina"
        WITHDRAW -> "Efectivo para la caja"; SETTLE -> "Depósito de las tarjetas"; FEE -> "Comisión de tarjetas"
        DRAW -> "Retiro del dueño"; LOAN -> "Cuota de préstamo"; LENT -> "Préstamo a un cliente"; else -> k
    }

    fun statusLabel(s: String) = when (s) {
        PENDING -> "Por confirmar"; CONFIRMED -> "Confirmada"; MISSING -> "No llegó"; RESOLVED -> "Resuelta a mano"; VOID -> "Anulado"; else -> ""
    }

    /**
     * Depósito de las tarjetas: lo que se quedó el procesador. La comisión es [pct] % de lo cobrado, su ITBIS el 18 % de la
     * comisión y la retención la que se escriba. Si llegó otro monto al banco ([arrived]), la diferencia va a la comisión.
     */
    fun settle(gross: Long, pct: Double, retention: Long, arrived: Long? = null): Settle {
        val fee = Math.round(gross * pct / 100.0)
        val tax = Math.round(fee * FEE_TAX_PCT / 100.0)
        val expected = gross - fee - tax - retention
        val net = arrived ?: expected
        return Settle(gross, fee + (expected - net), tax, retention, net, expected - net)
    }

    /** "Popular ••4521" */
    fun short(name: String, last4: String) = if (last4.isBlank()) name else "$name ••$last4"
    fun short(a: com.vitrinapos.db.BankAccount) = short(a.name, a.last4)

    /** Solo los últimos 4 números de la cuenta. */
    fun cleanLast4(x: String) = x.filter { it.isDigit() }.takeLast(4)

    /**
     * Revisa las formas de un cobro contra lo que falta por cobrar [due]. Devuelve el problema en palabras sencillas o null.
     * La suma debe dar exacto; el vuelto solo sale del efectivo.
     */
    fun problem(parts: List<PayPart>, due: Long, sym: String = "RD$"): String? {
        if (parts.isEmpty()) return "Elige cómo paga"
        parts.forEach { p ->
            if (p.method !in combinable) return "Forma de pago no válida: ${p.method}"
            if (p.amount <= 0) return "Cada forma de pago lleva un monto mayor que cero"
            if (p.method == PaymentMethods.CASH && p.received != 0L && p.received < p.amount) return "En efectivo recibió menos de lo que cubre"
        }
        if (parts.count { it.method == PaymentMethods.CASH } > 1) return "Pon todo el efectivo en una sola fila"
        if (parts.count { it.method == PaymentMethods.CREDIT } > 1) return "Pon todo el crédito en una sola fila"
        val sum = parts.sumOf { it.amount }
        if (sum < due) return "Falta ${Money.format(due - sum, sym)} por repartir"
        if (sum > due) return "Las formas suman ${Money.format(sum - due, sym)} de más"
        return null
    }

    /** Texto de la forma de pago de la venta: la forma si es una sola, "Combinado" si son varias. */
    fun methodOf(parts: List<PayPart>): String = parts.map { it.method }.distinct().singleOrNull() ?: PaymentMethods.COMBINED

    /**
     * Propone cómo devolver [refund] por las mismas formas con que se pagó (sin el crédito: eso ya bajó lo que se debe).
     * Reparte en proporción y lo que sobra de redondear va a la primera.
     */
    fun proposeRefund(pays: List<com.vitrinapos.db.SalePay>, refund: Long): List<PayPart> {
        val paid = pays.filter { it.method != PaymentMethods.CREDIT && it.amount > 0 && it.status != MISSING }
        if (refund <= 0) return emptyList()
        if (paid.isEmpty()) return listOf(PayPart(PaymentMethods.CASH, refund))
        val total = paid.sumOf { it.amount }.coerceAtLeast(1)
        val parts = paid.map { PayPart(it.method, refund * it.amount / total, accountId = it.accountId) }.toMutableList()
        val diff = refund - parts.sumOf { it.amount }
        parts[0] = parts[0].copy(amount = parts[0].amount + diff)
        return parts.filter { it.amount > 0 }
    }
}

/** Una tarjeta de "Caja y bancos": la caja de un equipo, un banco o las tarjetas por depositar. */
data class MoneyAccount(
    val kind: String,
    val id: Long?,
    val name: String,
    val detail: String,
    val balance: Long,
    val pending: Long = 0,
    val pendingCount: Int = 0,
    val account: com.vitrinapos.db.BankAccount? = null,
    /** Caja: el equipo y su turno abierto (si lo hay). */
    val deviceId: String = "",
    val session: com.vitrinapos.db.CashSession? = null,
    /** Caja: el nombre del equipo ("imac-de-bladi", "Celular de Bladimir"; vacío si no se sabe) y su última venta del turno. */
    val deviceName: String = "",
    val lastSaleAt: Long? = null,
    /** Caja: el dinero del dueño apartado en esa gaveta (abonos de deudas personales): está ahí, pero no es del negocio. */
    val ownerApartado: Long = 0,
)

/** Lo que muestra "Caja y bancos": cada cuenta y el total. */
data class MoneyOverview(val accounts: List<MoneyAccount>, val pendingCount: Int, val pendingAmount: Long, val missing: Int) {
    val total: Long get() = accounts.sumOf { it.balance }
    /** Lo que hay en las gavetas (con el dinero del dueño apartado), en los bancos y en las tarjetas por depositar. */
    val inCash: Long get() = accounts.filter { it.kind == Banks.CASH }.sumOf { it.balance }
    val inBanks: Long get() = accounts.filter { it.kind == Banks.BANK }.sumOf { it.balance }
    val inCards: Long get() = accounts.filter { it.kind == Banks.CARDS }.sumOf { it.balance }
    val ownerApartado: Long get() = accounts.sumOf { it.ownerApartado }
    /** "Dinero del negocio hoy": todo menos el dinero del dueño apartado en las cajas. */
    val businessTotal: Long get() = total - ownerApartado
    /** Cajas que siguen abiertas desde otro día (¿se quedaron abiertas?). */
    fun staleCash(now: Long = Time.now()): List<MoneyAccount> =
        accounts.filter { it.kind == Banks.CASH && it.session?.closedAt == null && it.session?.let { s -> CashCounts.stale(s.openedAt, now) } == true }
}

/** Una transferencia por confirmar (o que no llegó), con su venta o su abono. */
data class TransferCheck(val move: com.vitrinapos.db.BankMove, val account: com.vitrinapos.db.BankAccount?, val saleNumber: Long?, val clientName: String, val ref: String)

/** Cómo queda un depósito de las tarjetas: [diff] es lo que llegó de menos (va a la comisión; negativo si llegó de más). */
data class Settle(val gross: Long, val fee: Long, val feeTax: Long, val retention: Long, val net: Long, val diff: Long) {
    val costs get() = fee + feeTax + retention
}
