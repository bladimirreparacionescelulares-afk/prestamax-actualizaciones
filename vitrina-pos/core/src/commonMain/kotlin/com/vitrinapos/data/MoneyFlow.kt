package com.vitrinapos.data

import kotlinx.coroutines.withContext

/**
 * Caja y bancos (Fase 2): el flujo de dinero. Cuánto entró y cuánto salió del negocio cada mes, y en qué.
 *
 * No es la ganancia (eso está en Contabilidad): es el dinero que se movió. Una venta a crédito no entra hasta que el
 * cliente abona; una compra a crédito no sale hasta que se paga. Pasar dinero de una cuenta propia a otra (depositar la
 * caja, mover entre bancos, sacar efectivo para la caja o el depósito de las tarjetas) no es entrada ni salida.
 */
object MoneyFlow {
    const val SALES = "Ventas cobradas"
    const val CREDITS = "Abonos de clientes"
    const val SUPPLIERS = "Pagos a suplidores"
    const val EXPENSES = "Gastos"
    const val PAYROLL = "Nómina"
    const val CARD_FEES = "Comisiones de tarjetas"
    const val OTHER_IN = "Otras entradas"
    const val OTHER_OUT = "Otras salidas"
    val order = listOf(SALES, CREDITS, SUPPLIERS, EXPENSES, PAYROLL, CARD_FEES, OTHER_IN, OTHER_OUT)

    /** Todas las cuentas, o solo las cajas. Una cuenta de banco se elige por su id. */
    const val ALL = "ALL"
    const val CASH = "CAJA"

    /** Un movimiento de dinero: + entró, − salió. */
    data class Item(val at: Long, val category: String, val amount: Long, val text: String = "")

    /** Un mes: lo que entró, lo que salió y cada categoría. */
    data class Month(val year: Int, val month: Int, val items: List<Item>) {
        val inflow get() = items.filter { it.amount > 0 }.sumOf { it.amount }
        val outflow get() = -items.filter { it.amount < 0 }.sumOf { it.amount }
        val left get() = inflow - outflow
        fun byCategory(): List<Pair<String, Long>> = order.mapNotNull { c -> items.filter { it.category == c }.takeIf { it.isNotEmpty() }?.let { c to it.sumOf { i -> i.amount } } }
        val label get() = listOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic")[month - 1]
    }

    /** Los [count] meses que terminan en el de [now] (el más viejo primero). */
    fun months(count: Int, now: Long = Time.now()): List<Pair<Int, Int>> {
        val d = Time.local(now).date
        return (count - 1 downTo 0).map { back ->
            var y = d.year; var m = d.monthNumber - back
            while (m <= 0) { m += 12; y-- }
            y to m
        }
    }

    fun group(items: List<Item>, months: List<Pair<Int, Int>>): List<Month> {
        val by = items.groupBy { Time.local(it.at).date.let { d -> d.year to d.monthNumber } }
        return months.map { (y, m) -> Month(y, m, by[y to m].orEmpty()) }
    }

    /** Pagos en efectivo de la nómina, avances, comisiones, regalía, liquidaciones y TSS (los viejos se reconocen por el texto). */
    internal val payrollRefs = setOf("payroll", "advance", "commission", "gov", "severance")
    internal fun isPayrollCash(ref: String, note: String) = ref in payrollRefs ||
        listOf("Nómina ", "Avance a ", "Comisión · ", "Regalía pascual · ", "Liquidación de ", "Pago TSS", "Pago INFOTEP", "Pago IR-3").any { note.startsWith(it) }

    /** Las hojas para exportar: un resumen por mes y el detalle. */
    fun sheets(months: List<Month>, account: String): List<Pair<String, List<List<String>>>> {
        fun n(c: Long) = String.format(java.util.Locale.US, "%.2f", c / 100.0)
        val head = listOf("Concepto") + months.map { "${it.label} ${it.year}" }
        val rows = mutableListOf(head)
        order.forEach { c -> rows += listOf(c) + months.map { m -> n(m.items.filter { it.category == c }.sumOf { it.amount }) } }
        rows += listOf("Entró") + months.map { n(it.inflow) }
        rows += listOf("Salió") + months.map { n(-it.outflow) }
        rows += listOf("Quedó") + months.map { n(it.left) }
        val detail = listOf(listOf("Fecha", "Concepto", "Detalle", "Monto")) + months.flatMap { it.items }.sortedBy { it.at }
            .map { listOf(Time.date(it.at), it.category, it.text, n(it.amount)) }
        return listOf("Flujo de dinero" to (listOf(listOf("Cuenta: $account")) + listOf(listOf("")) + rows), "Detalle" to detail)
    }
}

/**
 * Los movimientos de dinero de [from, to) para [account] ([MoneyFlow.ALL], [MoneyFlow.CASH] o el id de una cuenta).
 * Con "Todas" se cuenta cada cosa una sola vez, salga de donde salga (también lo que se pagó por fuera de Vitrina).
 */
suspend fun Repository.moneyFlow(from: Long, to: Long, account: String = MoneyFlow.ALL): List<MoneyFlow.Item> = withContext(platform.io) {
    val out = mutableListOf<MoneyFlow.Item>()
    fun add(at: Long, cat: String, amount: Long, text: String = "") { if (amount != 0L) out += MoneyFlow.Item(at, cat, amount, text) }
    val payables = HashMap<Long, com.vitrinapos.db.Payable?>()
    fun payable(id: Long) = payables.getOrPut(id) { db.payableQueries.byId(id).executeAsOneOrNull() }
    /** Un pago de cuenta por pagar: a un suplidor, o un gasto (luz, alquiler…). */
    fun payableCat(p: com.vitrinapos.db.Payable?) = when {
        p == null -> MoneyFlow.SUPPLIERS
        p.supplierName == "DGII" -> MoneyFlow.OTHER_OUT
        Accounting.isExpensePayable(p.kind, p.supplierName, p.concept, p.purchaseId) -> MoneyFlow.EXPENSES
        else -> MoneyFlow.SUPPLIERS
    }
    val sales = db.saleQueries.selectBetween(from, to).executeAsList().filter { it.status != SaleStatus.VOID }
    val pays = db.bankQueries.paysBetween(from, to).executeAsList().groupBy { it.saleId }
    // El dinero del dueño apartado en la caja (abonos de deudas personales) no es del negocio: no entra ni sale.
    val cashMoves = db.cashSessionQueries.movesBetween(from, to).executeAsList().filter { it.ref != Debts.OWNER_CASH }
    // Deudas sin venta del negocio: sus abonos son abonos de clientes (las personales no cuentan).
    val debtPays = db.debtQueries.paysBetween(from, to).executeAsList().filter { it.personal == 0L && it.status == Banks.OK }
    val payments = db.payableQueries.paymentsBetween(from - 120_000L, to + 120_000L).executeAsList().map { it.amount to it.createdAt }
    // El abono del taller que "ya estaba en la caja" sí es dinero que entró (en efectivo), aunque no se sume a la caja de hoy.
    val moneyMethods = setOf(PaymentMethods.CASH, PaymentMethods.CARD, PaymentMethods.TRANSFER, PaymentMethods.IN_DRAWER)
    fun saleText(s: com.vitrinapos.db.Sale) = "Venta #${saleNumberText(s.number)}"
    when (account) {
        MoneyFlow.ALL -> {
            for (s in sales) {
                val p = pays[s.id]
                val paid = if (!p.isNullOrEmpty()) p.filter { it.method in moneyMethods && it.status != Banks.MISSING && it.status != Banks.RESOLVED }.sumOf { it.amount }
                    else if (s.paymentMethod in moneyMethods) (s.total - s.giftPaid - s.insured - s.balance).coerceAtLeast(0) else 0L
                add(s.createdAt, MoneyFlow.SALES, paid, saleText(s))
            }
            // Cambiar por otro producto (84): lo devuelto en vale de cambio no salió (sale cuando se devuelve en efectivo).
            val toVale = voucherOfReturnsSync(from, to)
            for (r in db.inventoryQueries.returnsBetween(from, to).executeAsList()) {
                val owed = if (r.owedOff >= 0) r.owedOff.coerceAtMost(r.total) else 0L
                add(r.createdAt, MoneyFlow.OTHER_OUT, -(r.total - owed - (toVale[r.id] ?: 0L)).coerceAtLeast(0), "Devolución de la venta")
            }
            db.creditQueries.between(from, to).executeAsList().filter { it.status == CreditStatus.OK }
                .forEach { add(it.createdAt, MoneyFlow.CREDITS, it.amount, "Abono #${it.number}") }
            debtPays.forEach { add(it.createdAt, MoneyFlow.CREDITS, it.amount, "Abono de deuda #${it.number}") }
            db.payableQueries.paymentsBetween(from, to).executeAsList().forEach { pp ->
                val p = payable(pp.payableId)
                add(pp.createdAt, payableCat(p), -pp.amount, p?.let { it.supplierName.ifBlank { it.concept } }.orEmpty())
            }
            // Compras de contado (las a crédito salen cuando se pagan).
            db.inventoryQueries.purchasesBetween(from, to).executeAsList()
                .filter { it.paymentMethod != PaymentMethods.CREDIT && db.payableQueries.byPurchase(it.id).executeAsList().isEmpty() }
                .forEach { add(it.docDate, MoneyFlow.SUPPLIERS, -it.total, "Compra a ${it.supplierName.ifBlank { "suplidor" }}") }
            for (c in cashMoves) when (c.type) {
                CashMoveType.EXPENSE -> if (!Accounting.isPayablePayment(c.ref, c.note, c.amount, c.createdAt, payments)) add(c.createdAt, MoneyFlow.EXPENSES, -c.amount, c.note)
                CashMoveType.OUT -> if (!MoneyFlow.isPayrollCash(c.ref, c.note)) add(c.createdAt, MoneyFlow.OTHER_OUT, -c.amount, c.note)
                CashMoveType.IN -> if (!c.ref.startsWith("bank:")) add(c.createdAt, MoneyFlow.OTHER_IN, c.amount, c.note)
                // Un vale de cambio devuelto en efectivo (las demás devoluciones ya cuentan arriba).
                CashMoveType.REFUND -> if (c.ref == ChangeVouchers.CASH_REF) add(c.createdAt, MoneyFlow.OTHER_OUT, -c.amount, c.note)
            }
            for (m in db.bankQueries.movesBetween(from, to).executeAsList()) {
                if (m.status != Banks.OK && m.status != Banks.PENDING) continue
                when (m.kind) {
                    Banks.EXPENSE -> add(m.createdAt, MoneyFlow.EXPENSES, m.amount, m.note)
                    Banks.INCOME -> add(m.createdAt, MoneyFlow.OTHER_IN, m.amount, m.note)
                    Banks.FEE -> add(m.createdAt, MoneyFlow.CARD_FEES, m.amount, m.note)
                    // Cierre del año: lo que sacó el dueño y las cuotas de los préstamos que salieron del banco.
                    Banks.DRAW, Banks.LOAN -> add(m.createdAt, MoneyFlow.OTHER_OUT, m.amount, m.note)
                    // Deudas sin venta: el préstamo a un cliente que salió del banco.
                    Banks.LENT -> add(m.createdAt, MoneyFlow.OTHER_OUT, m.amount, m.note)
                }
            }
            db.payrollQueries.payrollsPaidBetween(from, to).executeAsList().forEach { add(it.paidAt, MoneyFlow.PAYROLL, -it.net, "Nómina ${Time.date(it.fromAt)} al ${Time.date(it.toAt - 1)}") }
            db.payrollQueries.advancesBetween(from, to).executeAsList().forEach { add(it.createdAt, MoneyFlow.PAYROLL, -it.amount, "Avance a ${it.userName}") }
            db.timeClockQueries.paysBetween(from, to).executeAsList().forEach { add(it.paidAt, MoneyFlow.PAYROLL, -it.amount, (if (it.note.startsWith(Bonus.NOTE)) "Regalía pascual " else "Comisión ") + it.name) }
            db.payrollQueries.severancesPaidBetween(from, to).executeAsList().forEach { add(it.paidAt, MoneyFlow.PAYROLL, -it.net, "Liquidación de ${it.userName}") }
            db.payrollQueries.govPaidBetween(from, to).executeAsList().filter { it.source != Gov.PRIOR }
                .forEach { add(it.paidAt, MoneyFlow.PAYROLL, -(it.amount + it.surcharge), "Pago ${Gov.short(it.kind)} de ${Gov.periodName(it.period)}") }
        }
        MoneyFlow.CASH -> {
            for (s in sales) {
                val p = pays[s.id]
                val cash = if (!p.isNullOrEmpty()) p.filter { it.method == PaymentMethods.CASH || it.method == PaymentMethods.IN_DRAWER }.sumOf { it.amount }
                    else if (s.paymentMethod == PaymentMethods.CASH || s.paymentMethod == PaymentMethods.IN_DRAWER) (s.total - s.giftPaid - s.insured).coerceAtLeast(0) else 0L
                add(s.createdAt, MoneyFlow.SALES, cash, saleText(s))
            }
            db.creditQueries.between(from, to).executeAsList().filter { it.status == CreditStatus.OK && it.method == PaymentMethods.CASH }
                .forEach { add(it.createdAt, MoneyFlow.CREDITS, it.amount, "Abono #${it.number}") }
            debtPays.filter { it.method == PaymentMethods.CASH }.forEach { add(it.createdAt, MoneyFlow.CREDITS, it.amount, "Abono de deuda #${it.number}") }
            for (c in cashMoves) when (c.type) {
                CashMoveType.EXPENSE -> {
                    val pid = c.ref.removePrefix("payable:").toLongOrNull()?.takeIf { c.ref.startsWith("payable:") }
                    val cat = when {
                        pid != null -> payableCat(payable(pid))
                        Accounting.isPayablePayment(c.ref, c.note, c.amount, c.createdAt, payments) -> MoneyFlow.SUPPLIERS
                        else -> MoneyFlow.EXPENSES
                    }
                    add(c.createdAt, cat, -c.amount, c.note)
                }
                CashMoveType.OUT -> add(c.createdAt, if (MoneyFlow.isPayrollCash(c.ref, c.note)) MoneyFlow.PAYROLL else MoneyFlow.OTHER_OUT, -c.amount, c.note)
                CashMoveType.IN -> if (!c.ref.startsWith("bank:")) add(c.createdAt, MoneyFlow.OTHER_IN, c.amount, c.note)
                CashMoveType.REFUND -> add(c.createdAt, MoneyFlow.OTHER_OUT, -c.amount, c.note)
            }
        }
        else -> {
            val id = account.toLongOrNull() ?: return@withContext emptyList()
            for (m in db.bankQueries.accountMovesBetween(id, from, to).executeAsList()) {
                if (m.status != Banks.OK && m.status != Banks.PENDING) continue
                if (m.kind in Banks.internal) continue
                val cat = when (m.kind) {
                    Banks.SALE, Banks.ONLINE -> MoneyFlow.SALES
                    Banks.CREDIT -> MoneyFlow.CREDITS
                    Banks.EXPENSE -> MoneyFlow.EXPENSES
                    Banks.INCOME -> MoneyFlow.OTHER_IN
                    Banks.FEE -> MoneyFlow.CARD_FEES
                    Banks.PAYROLL -> MoneyFlow.PAYROLL
                    Banks.PAY -> m.link.substringAfter("payablePay:", "").toLongOrNull()?.let { pid ->
                        db.payableQueries.paymentById(pid).executeAsOneOrNull()?.let { payableCat(payable(it.payableId)) }
                    } ?: MoneyFlow.SUPPLIERS
                    else -> if (m.amount >= 0) MoneyFlow.OTHER_IN else MoneyFlow.OTHER_OUT
                }
                add(m.createdAt, cat, m.amount, m.note)
            }
        }
    }
    out.sortedBy { it.at }
}
