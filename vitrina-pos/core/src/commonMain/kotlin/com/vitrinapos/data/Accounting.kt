package com.vitrinapos.data

import kotlinx.coroutines.withContext
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * Contabilidad ligera: lo que ganó el negocio en el mes, el ITBIS, lo que tiene y el paquete para el contador.
 * No es un sistema contable: resume lo que ya está en Vitrina (ventas, compras, gastos, caja, cuentas).
 */
object Accounting {
    const val CASH = "cash"
    const val PAYABLE = "payable"
    /** Una factura recibida que se marcó como gasto ("Es un gasto, no mercancía") y no está en Por pagar. */
    const val ECF = "ecf"
    const val COMMISSION = "commission"
    const val PAYROLL = "payroll"
    const val COMMISSIONS = "Nómina y comisiones"
    const val GOV = "gov"
    /** Caja y bancos (Fase 2): un gasto pagado desde un banco y lo que se quedó el procesador de tarjetas. */
    const val BANK = "bank"
    const val SETTLE = "settle"
    /** Cierre del año: el interés de una cuota de un préstamo del negocio (el capital no es gasto). */
    const val LOAN = "loan"
    const val SURCHARGES = "Recargos de la TSS y la DGII"
    /** Lo que se le debe a la TSS, al INFOTEP y a la DGII por la nómina (cuenta del libro diario). */
    const val GOV_PAYABLE = "TSS, ISR e INFOTEP por pagar"

    fun categories(s: AppSettings) = s.expenseCats.split(';').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Un gasto del mes: de la caja, de una cuenta por pagar o una comisión pagada. */
    data class Expense(val source: String, val id: Long, val date: Long, val text: String, val detail: String, val amount: Long, val category: String)

    data class Month(
        val year: Int, val month: Int,
        val sales: Long, val cost: Long, val salesTax: Long, val count: Int,
        val expenses: List<Expense>,
        val itbisSales: Long, val itbisPurchases: Long, val itbisToPay: Long,
        /** Otros ingresos: el interés cobrado de los préstamos del negocio a clientes (deudas sin venta). No es venta. */
        val otherIncome: Long = 0,
    ) {
        val gross get() = sales - cost
        val margin get() = if (sales > 0) gross * 100.0 / sales else 0.0
        val totalExpenses get() = expenses.sumOf { it.amount }
        val profit get() = gross + otherIncome - totalExpenses
        val unclassified get() = expenses.filter { it.category.isBlank() }
        fun byCategory(): List<Pair<String, Long>> = expenses.groupBy { it.category }.map { (c, l) -> c to l.sumOf { it.amount } }
            .sortedWith(compareBy({ it.first.isBlank() }, { -it.second }))
    }

    data class Holdings(val cash: Long, val inventory: Long, val receivable: Long, val payable: Long)

    /** Una línea del libro diario. */
    data class Entry(val date: Long, val account: String, val detail: String, val debit: Long, val credit: Long)

    fun range(year: Int, month: Int): Pair<Long, Long> {
        val d = LocalDate(year, month, 1)
        return Time.startOfDay(d) to Time.startOfDay(d.plus(DatePeriod(months = 1)))
    }

    fun monthName(year: Int, month: Int) =
        listOf("Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio", "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre")[month - 1] + " $year"

    /**
     * El pago de una cuenta en efectivo (ya cuenta en la cuenta por pagar). Los pagos viejos no tienen referencia:
     * se reconocen por el texto y porque hay un pago de cuenta por pagar del mismo monto a la misma hora.
     */
    internal fun isPayablePayment(ref: String, note: String, amount: Long, at: Long, payments: List<Pair<Long, Long>>) =
        ref.startsWith("payable:") || (ref.isEmpty() && note.startsWith("Pago a ") && payments.any { (a, t) -> a == amount && kotlin.math.abs(t - at) <= 120_000L })

    /** Las cuentas por pagar que son gasto (no las compras de mercancía ni las retenciones para la DGII). */
    internal fun isExpensePayable(kind: String, supplier: String, concept: String, purchaseId: Long? = null) =
        (kind == Payables.EXPENSE || kind == Payables.OTHER || (kind == Payables.ECF && purchaseId == null)) && !(supplier == "DGII" && concept.startsWith("Retenciones"))

    /** Sugiere una categoría por lo que se escribió, mirando gastos anteriores ya clasificados. */
    fun suggest(text: String, known: List<Pair<String, String>>, cats: List<String>): String? {
        val t = text.trim().lowercase()
        if (t.length < 3) return null
        val words = t.split(' ', ',', '.', '·').filter { it.length >= 4 }
        known.lastOrNull { (k, c) -> c.isNotBlank() && k.lowercase().split(' ', ',', '.', '·').any { it.length >= 4 && it in words } }?.let { return it.second }
        // Palabras comunes en República Dominicana.
        val hints = mapOf(
            "Luz, agua e internet" to listOf("edenorte", "edesur", "edeeste", "luz", "agua", "inapa", "caasd", "coraasan", "internet", "claro", "altice", "viva", "wind", "teléfono", "telefono"),
            "Alquiler" to listOf("alquiler", "renta", "local"),
            "Transporte" to listOf("gasolina", "gasoil", "combustible", "pasaje", "taxi", "uber", "peaje", "parqueo", "delivery", "mensajería", "mensajeria", "transporte"),
            "Mantenimiento" to listOf("reparación", "reparacion", "mantenimiento", "limpieza", "pintura", "plomero", "electricista"),
            "Publicidad" to listOf("publicidad", "anuncio", "facebook", "instagram", "volantes", "letrero"),
            COMMISSIONS to listOf("sueldo", "salario", "nómina", "nomina", "comisión", "comision", "quincena"),
        )
        return hints.entries.firstOrNull { (cat, ws) -> cat in cats && ws.any { t.contains(it) } }?.key
    }
}

/** El resumen del mes: ventas, costo, gastos por categoría e ITBIS. */
suspend fun Repository.accountingMonth(year: Int, month: Int): Accounting.Month {
    val (from, to) = Accounting.range(year, month)
    val dgii = runCatching { dgiiMonth(year, month) }.getOrNull()
    return withContext(platform.io) {
        val sales = db.saleQueries.selectBetween(from, to).executeAsList().filter { it.status != SaleStatus.VOID }
        val returns = db.inventoryQueries.returnsBetween(from, to).executeAsList()
        val net = sales.sumOf { it.total - it.tax } - returns.sumOf { it.total - it.tax }
        val cost = sales.sumOf { it.costTotal } - returns.sumOf { it.cost }
        val tax = sales.sumOf { it.tax } - returns.sumOf { it.tax }
        val expenses = mutableListOf<Accounting.Expense>()
        cashExpenses(from, to)
            .forEach { expenses += Accounting.Expense(Accounting.CASH, it.id, it.createdAt, it.note, "Caja · ${it.userName}", it.amount, it.category) }
        db.payableQueries.createdBetween(from, to).executeAsList()
            .filter { it.status != Payables.VOID && Accounting.isExpensePayable(it.kind, it.supplierName, it.concept, it.purchaseId) }
            .forEach { expenses += Accounting.Expense(Accounting.PAYABLE, it.id, it.createdAt, it.concept.ifBlank { it.supplierName },
                "Por pagar" + (if (it.supplierName.isNotBlank()) " · ${it.supplierName}" else "") + if (it.status == Payables.PAID) " · pagado" else "", it.amount, it.category) }
        expenses += ecfExpenses(from, to, withDetail = true)
        db.timeClockQueries.paysBetween(from, to).executeAsList()
            .forEach { expenses += Accounting.Expense(Accounting.COMMISSION, it.id, it.paidAt, (if (it.note.startsWith(Bonus.NOTE)) "Regalía pascual " else "Comisión ") + it.name, "Empleados", it.amount, Accounting.COMMISSIONS) }
        // Nómina pagada: el bruto y lo que aporta el patrono (TSS, riesgos e INFOTEP).
        db.payrollQueries.payrollsPaidBetween(from, to).executeAsList()
            .forEach { expenses += Accounting.Expense(Accounting.COMMISSION, it.id, it.paidAt, "Nómina ${Time.date(it.fromAt)} al ${Time.date(it.toAt - 1)}", "Empleados", it.gross + it.employer, Accounting.COMMISSIONS) }
        // Liquidaciones: lo pagado al empleado y lo que aporta el patrono.
        db.payrollQueries.severancesPaidBetween(from, to).executeAsList()
            .forEach { expenses += Accounting.Expense(Accounting.COMMISSION, it.id, it.paidAt, "Liquidación de ${it.userName}", "Empleados", it.gross + it.employer, Accounting.COMMISSIONS) }
        // Pagos a la TSS y la DGII: lo de la nómina ya es gasto; solo los recargos cuentan aquí.
        db.payrollQueries.govPaidBetween(from, to).executeAsList().filter { it.surcharge > 0 && it.source != Gov.PRIOR }
            .forEach { expenses += Accounting.Expense(Accounting.GOV, it.id, it.paidAt, "Recargos ${Gov.short(it.kind)} de ${Gov.periodName(it.period)}", Gov.sourceLabel(it.source), it.surcharge, Accounting.SURCHARGES) }
        expenses += bankExpenses(from, to, withDetail = true)
        expenses += loanInterest(from, to, withDetail = true)
        expenses += forgivenDebts(from, to)
        Accounting.Month(
            year, month, net, cost, tax, sales.size, expenses.sortedBy { it.date },
            dgii?.salesItbis ?: tax, dgii?.purchasesItbis ?: 0, dgii?.itbisToPay ?: tax,
            otherIncome = debtInterest(from, to),
        )
    }
}

/** Lo que tiene el negocio hoy: efectivo en las cajas abiertas, inventario al costo, lo que le deben y lo que debe. */
suspend fun Repository.holdings(): Accounting.Holdings = withContext(platform.io) {
    // El dinero del dueño apartado en la gaveta (abonos de deudas personales) no es del negocio.
    val cash = db.cashSessionQueries.allOpen().executeAsList().sumOf { expectedCashNow(it) - ownerPendingSync(it.deviceId).sumOf { p -> p.amount } }
    val inventory = db.productQueries.inventoryValue().executeAsOne()
    // Solo las ventas con saldo (no todas las ventas del negocio) y las deudas sin venta del negocio (las personales no).
    val receivable = db.saleQueries.receivables().executeAsList().sumOf { it.balance } + businessDebtBalanceSync()
    // Lo que se debe: cuentas por pagar y lo pendiente con la TSS y la DGII de la nómina.
    val payable = db.payableQueries.openAll().executeAsList().sumOf { it.balance } + govDuesSync().sumOf { it.left }
    Accounting.Holdings(cash, inventory, receivable, payable)
}

/** Gastos ya clasificados (texto, categoría), para sugerir la categoría de uno nuevo. */
suspend fun Repository.classifiedExpenses(): List<Pair<String, String>> = withContext(platform.io) {
    val from = Time.addDays(Time.startOfDay(), -365)
    db.cashSessionQueries.movesBetween(from, Long.MAX_VALUE).executeAsList().filter { it.category.isNotBlank() }.map { it.note to it.category } +
        db.payableQueries.createdBetween(from, Long.MAX_VALUE).executeAsList().filter { it.category.isNotBlank() }.map { it.concept.ifBlank { it.supplierName } to it.category }
}

suspend fun Repository.setExpenseCategory(e: Accounting.Expense, category: String) {
    if (e.source != Accounting.COMMISSION && e.source != Accounting.LOAN && e.source != Debts.ACCOUNTING_SOURCE) setExpenseCategory(e.source, e.id, category)
}

/**
 * Libro diario del mes: un asiento por día para las ventas (y su costo), uno por cada devolución, compra, gasto,
 * pago de cuenta, abono de cliente y comisión pagada. Cada asiento cuadra (débitos = créditos).
 */
suspend fun Repository.journal(year: Int, month: Int): List<Accounting.Entry> = withContext(platform.io) {
    val (from, to) = Accounting.range(year, month)
    val out = mutableListOf<Accounting.Entry>()
    fun pair(date: Long, detail: String, debit: String, credit: String, amount: Long) {
        if (amount == 0L) return
        out += Accounting.Entry(date, debit, detail, amount, 0); out += Accounting.Entry(date, credit, "", 0, amount)
    }
    val cashAcc = "Caja y bancos"
    // Ventas: un asiento por día (contado y a crédito por separado).
    val sales = db.saleQueries.selectBetween(from, to).executeAsList().filter { it.status != SaleStatus.VOID }
    sales.groupBy { Time.startOfDay(it.createdAt) }.toSortedMap().forEach { (day, list) ->
        val credit = list.filter { it.dueAt != null }
        val cash = list - credit.toSet()
        for ((l, acc, label) in listOf(Triple(cash, cashAcc, "Ventas del día (contado)"), Triple(credit, "Cuentas por cobrar", "Ventas del día (a crédito)"))) {
            if (l.isEmpty()) continue
            val total = l.sumOf { it.total }; val tax = l.sumOf { it.tax }
            out += Accounting.Entry(day, acc, label, total, 0)
            out += Accounting.Entry(day, "Ventas", "", 0, total - tax)
            if (tax != 0L) out += Accounting.Entry(day, "ITBIS por pagar", "", 0, tax)
        }
        pair(day, "Costo de lo vendido", "Costo de ventas", "Inventario", list.sumOf { it.costTotal })
    }
    db.inventoryQueries.returnsBetween(from, to).executeAsList().sortedBy { it.createdAt }.forEach { r ->
        out += Accounting.Entry(r.createdAt, "Devoluciones en ventas", "Devolución de la venta #${r.saleId}", r.total - r.tax, 0)
        if (r.tax != 0L) out += Accounting.Entry(r.createdAt, "ITBIS por pagar", "", r.tax, 0)
        // Lo que rebajó de lo que debía el cliente va contra Cuentas por cobrar; lo devuelto, contra caja.
        // (Devoluciones anteriores a la 1.66.1 no lo guardaban: si la venta fue a crédito, todo contra Cuentas por cobrar.)
        val owed = if (r.owedOff >= 0) r.owedOff.coerceAtMost(r.total)
            else if (db.saleQueries.selectById(r.saleId).executeAsOneOrNull()?.dueAt != null) r.total else 0L
        if (owed > 0) out += Accounting.Entry(r.createdAt, "Cuentas por cobrar", "", 0, owed)
        if (r.total - owed > 0) out += Accounting.Entry(r.createdAt, cashAcc, "", 0, r.total - owed)
        pair(r.createdAt, "Mercancía devuelta", "Inventario", "Costo de ventas", r.cost)
    }
    // Compras de mercancía.
    db.inventoryQueries.purchasesBetween(from, to).executeAsList().forEach { p ->
        val onCredit = p.paymentMethod == PaymentMethods.CREDIT || db.payableQueries.byPurchase(p.id).executeAsList().isNotEmpty()
        out += Accounting.Entry(p.docDate, "Inventario", "Compra a ${p.supplierName.ifBlank { "suplidor" }}" + if (p.ncf.isNotBlank()) " · ${p.ncf}" else "", p.subtotal, 0)
        if (p.tax != 0L) out += Accounting.Entry(p.docDate, "ITBIS pagado", "", p.tax, 0)
        out += Accounting.Entry(p.docDate, if (onCredit) "Cuentas por pagar" else cashAcc, "", 0, p.total)
    }
    // Nómina: gasto (bruto + patrono) contra el neto pagado, las retenciones y aportes por pagar y los avances descontados.
    db.payrollQueries.payrollsPaidBetween(from, to).executeAsList().forEach { p ->
        val lines = Payroll.decodeLines(p.lines)
        val detail = "Nómina ${Time.date(p.fromAt)} al ${Time.date(p.toAt - 1)}"
        out += Accounting.Entry(p.paidAt, "Gasto: " + Accounting.COMMISSIONS, detail, p.gross + p.employer, 0)
        out += Accounting.Entry(p.paidAt, cashAcc, "", 0, p.net)
        val withheld = lines.sumOf { it.afp + it.sfs + it.isr } + p.employer
        if (withheld != 0L) out += Accounting.Entry(p.paidAt, Accounting.GOV_PAYABLE, "", 0, withheld)
        val adv = lines.sumOf { it.advances }
        if (adv != 0L) out += Accounting.Entry(p.paidAt, "Avances a empleados", "", 0, adv)
        val ded = lines.sumOf { it.deductions }
        if (ded != 0L) out += Accounting.Entry(p.paidAt, "Otros descuentos a empleados", "", 0, ded)
    }
    // Liquidaciones: como la nómina.
    db.payrollQueries.severancesPaidBetween(from, to).executeAsList().forEach { sv ->
        val d = Severance.decode(sv.detail) ?: return@forEach
        out += Accounting.Entry(sv.paidAt, "Gasto: " + Accounting.COMMISSIONS, "Liquidación de ${sv.userName}", sv.gross + sv.employer, 0)
        out += Accounting.Entry(sv.paidAt, cashAcc, "", 0, sv.net)
        val withheld = d.afp + d.sfs + d.isr + sv.employer
        if (withheld != 0L) out += Accounting.Entry(sv.paidAt, Accounting.GOV_PAYABLE, "", 0, withheld)
        if (d.advances != 0L) out += Accounting.Entry(sv.paidAt, "Avances a empleados", "", 0, d.advances)
    }
    // Pagos a la TSS, al INFOTEP y a la DGII: rebajan lo que se debe; los recargos son gasto.
    db.payrollQueries.govPaidBetween(from, to).executeAsList().filter { it.source != Gov.PRIOR }.forEach { g ->
        val text = "Pago ${Gov.short(g.kind)} de ${Gov.periodName(g.period)}" + if (g.ref.isNotBlank()) " · ${g.ref}" else ""
        if (g.amount != 0L) out += Accounting.Entry(g.paidAt, Accounting.GOV_PAYABLE, text, g.amount, 0)
        if (g.surcharge != 0L) out += Accounting.Entry(g.paidAt, "Gasto: " + Accounting.SURCHARGES, if (g.amount == 0L) text else "", g.surcharge, 0)
        out += Accounting.Entry(g.paidAt, cashAcc, "", 0, g.amount + g.surcharge)
    }
    db.payrollQueries.advancesBetween(from, to).executeAsList().forEach { a ->
        pair(a.createdAt, "Avance a ${a.userName}", "Avances a empleados", cashAcc, a.amount)
    }
    // Gastos.
    val m = accountingMonthNoDgii(from, to).filter { it.source != Accounting.PAYROLL }
    m.forEach { e ->
        val acc = "Gasto: " + e.category.ifBlank { "sin clasificar" }
        pair(e.date, e.text, acc, if (e.source == Accounting.PAYABLE) "Cuentas por pagar" else cashAcc, e.amount)
    }
    // Pagos de cuentas por pagar y abonos de clientes.
    db.payableQueries.paymentsBetween(from, to).executeAsList().filter { it.status != Payables.VOID }.forEach { p ->
        pair(p.createdAt, "Pago de cuenta por pagar", "Cuentas por pagar", cashAcc, p.amount)
    }
    db.creditQueries.between(from, to).executeAsList().filter { it.status == "OK" }.forEach { c ->
        pair(c.createdAt, "Abono de cliente (recibo #${c.number})", cashAcc, "Cuentas por cobrar", c.amount)
    }
    // Cierre del año: las cuotas de los préstamos (el interés es gasto; el capital baja la deuda), lo que sacó el dueño
    // (baja su capital, no es gasto) y los equipos pagados desde la caja.
    val lenders = db.yearEndQueries.loans().executeAsList().associateBy { it.id }
    db.yearEndQueries.loanPaysBetween(from, to).executeAsList().filter { it.source != YearEnd.OTHER }.forEach { p ->
        val name = lenders[p.loanId]?.lender ?: "préstamo"
        if (p.interest > 0) out += Accounting.Entry(p.paidAt, "Gasto: " + YearEnd.INTEREST, "Cuota del préstamo · $name", p.interest, 0)
        if (p.capital > 0) out += Accounting.Entry(p.paidAt, "Préstamos por pagar", if (p.interest > 0) "" else "Cuota del préstamo · $name", p.capital, 0)
        out += Accounting.Entry(p.paidAt, cashAcc, "", 0, p.interest + p.capital)
    }
    db.yearEndQueries.drawsBetween(from, to).executeAsList().forEach { d ->
        pair(d.drawnAt, "Retiro del dueño" + if (d.note.isNotBlank()) " · ${d.note}" else "", "Retiros del dueño", cashAcc, d.amount)
    }
    db.cashSessionQueries.movesBetween(from, to).executeAsList().filter { it.type == CashMoveType.OUT && it.ref == "asset" }.forEach { c ->
        pair(c.createdAt, c.note, "Equipos del negocio", cashAcc, c.amount)
    }
    // Deudas sin venta del negocio: el préstamo que sale (no es gasto: es lo que te deben), cada abono (el capital baja lo que
    // te deben; el interés es otro ingreso) y lo que se perdonó (gasto). La deuda de antes no mueve dinero al anotarla.
    val debts = db.debtQueries.listAll().executeAsList().filter { !Debts.isPersonal(it.kind) }.associateBy { it.id }
    debts.values.filter { it.kind == Debts.LOAN && it.createdAt in from until to }.forEach { d ->
        pair(d.createdAt, "Préstamo a ${d.clientName}", "Cuentas por cobrar", cashAcc, d.principal)
    }
    db.debtQueries.paysBetween(from, to).executeAsList().filter { it.personal == 0L && it.status == Banks.OK }.forEach { p ->
        val name = debts[p.debtId]?.clientName ?: "cliente"
        out += Accounting.Entry(p.createdAt, cashAcc, "Abono de deuda · $name (recibo #${p.number})", p.amount, 0)
        if (p.capital != 0L) out += Accounting.Entry(p.createdAt, "Cuentas por cobrar", "", 0, p.capital)
        if (p.interest != 0L) out += Accounting.Entry(p.createdAt, "Otros ingresos", "", 0, p.interest)
    }
    forgivenDebts(from, to).forEach { e -> pair(e.date, e.text, "Gasto: " + e.category, "Cuentas por cobrar", e.amount) }
    // Entradas al banco que no son ventas (intereses, un depósito de otro).
    db.bankQueries.movesBetween(from, to).executeAsList().filter { it.kind == Banks.INCOME && it.status == Banks.OK }.forEach { m ->
        pair(m.createdAt, m.note, cashAcc, "Otros ingresos", m.amount)
    }
    out.sortedBy { it.date }
}

/** Los gastos de caja del período, sin los pagos de cuentas por pagar (esos ya cuentan en la cuenta). */
private fun Repository.cashExpenses(from: Long, to: Long): List<com.vitrinapos.db.CashMove> {
    val payments = db.payableQueries.paymentsBetween(from - 120_000L, to + 120_000L).executeAsList().map { it.amount to it.createdAt }
    return db.cashSessionQueries.movesBetween(from, to).executeAsList()
        .filter { it.type == CashMoveType.EXPENSE && !Accounting.isPayablePayment(it.ref, it.note, it.amount, it.createdAt, payments) }
}

/** Los gastos del mes sin el ITBIS de la DGII (para el libro diario). */
private fun Repository.accountingMonthNoDgii(from: Long, to: Long): List<Accounting.Expense> {
    val list = mutableListOf<Accounting.Expense>()
    cashExpenses(from, to)
        .forEach { list += Accounting.Expense(Accounting.CASH, it.id, it.createdAt, it.note, "", it.amount, it.category) }
    db.payableQueries.createdBetween(from, to).executeAsList()
        .filter { it.status != Payables.VOID && Accounting.isExpensePayable(it.kind, it.supplierName, it.concept, it.purchaseId) }
        .forEach { list += Accounting.Expense(Accounting.PAYABLE, it.id, it.createdAt, it.concept.ifBlank { it.supplierName }, "", it.amount, it.category) }
    list += ecfExpenses(from, to, withDetail = false)
    db.timeClockQueries.paysBetween(from, to).executeAsList()
        .forEach { list += Accounting.Expense(Accounting.COMMISSION, it.id, it.paidAt, (if (it.note.startsWith(Bonus.NOTE)) "Regalía pascual " else "Comisión ") + it.name, "", it.amount, Accounting.COMMISSIONS) }
    list += bankExpenses(from, to, withDetail = false)
    return list
}

/** Deudas sin venta: el interés cobrado de las deudas del negocio (otros ingresos). Las personales no cuentan. */
internal fun Repository.debtInterest(from: Long, to: Long): Long =
    db.debtQueries.paysBetween(from, to).executeAsList().filter { it.personal == 0L && it.status == Banks.OK }.sumOf { it.interest }

/**
 * Deudas sin venta del negocio que se perdonaron en el período: lo que faltaba de capital (lo prestado o fiado que ya no se
 * cobra) es gasto. El interés perdonado nunca fue ingreso: no cuenta.
 */
internal fun Repository.forgivenDebts(from: Long, to: Long): List<Accounting.Expense> =
    db.debtQueries.listAll().executeAsList().filter { !Debts.isPersonal(it.kind) && it.status == Debts.FORGIVEN }.mapNotNull { d ->
        val at = Debts.forgivenAt(d.events) ?: d.updatedAt
        if (at !in from until to) return@mapNotNull null
        val capital = d.principal - db.debtQueries.paysOf(d.id).executeAsList().filter { it.status == Banks.OK }.sumOf { it.capital }
        if (capital <= 0) return@mapNotNull null
        Accounting.Expense(Debts.ACCOUNTING_SOURCE, d.id, at, "Deuda perdonada · ${d.clientName}", "Por cobrar", capital, Debts.FORGIVEN_CATEGORY)
    }

/** Cierre del año: el interés de cada cuota pagada de los préstamos del negocio (es gasto; el capital solo baja la deuda). */
private fun Repository.loanInterest(from: Long, to: Long, withDetail: Boolean): List<Accounting.Expense> {
    val loans = db.yearEndQueries.loans().executeAsList().associateBy { it.id }
    return db.yearEndQueries.loanPaysBetween(from, to).executeAsList().filter { it.interest > 0 }.map { p ->
        Accounting.Expense(Accounting.LOAN, p.id, p.paidAt, "Intereses · " + (loans[p.loanId]?.lender ?: "préstamo"),
            if (withDetail) "Préstamo · " + YearEnd.sourceLabel(p.source) else "", p.interest, YearEnd.INTEREST)
    }
}

/**
 * Facturas recibidas que son gasto ("Es un gasto, no mercancía", 61), por la fecha de la factura. Las que llegaron a crédito
 * ya cuentan como gasto en su cuenta por pagar: aquí solo las que no tienen cuenta.
 */
private fun Repository.ecfExpenses(from: Long, to: Long, withDetail: Boolean): List<Accounting.Expense> =
    db.ecfReceivedQueries.expenses(from - 62L * 86_400_000L).executeAsList().mapNotNull { r ->
        val date = EcfEntry.issuedAt(r.issuedOn) ?: r.receivedAt
        if (date !in from until to || db.payableQueries.byReceived(r.id).executeAsList().isNotEmpty()) return@mapNotNull null
        Accounting.Expense(Accounting.ECF, r.id, date, r.issuerName.ifBlank { r.issuerRnc } + " · " + r.encf,
            if (withDetail) "Factura recibida · gasto" else "", r.total, r.expenseCategory)
    }

/**
 * Caja y bancos (Fase 2): los gastos pagados desde un banco y lo que se quedó el procesador de tarjetas en cada depósito
 * (comisión, su ITBIS y la retención). El ITBIS de la comisión va como gasto: el procesador no da un comprobante (NCF)
 * por cada depósito, y sin NCF no se puede adelantar en el 606.
 */
private fun Repository.bankExpenses(from: Long, to: Long, withDetail: Boolean): List<Accounting.Expense> {
    val accounts = db.bankQueries.accounts().executeAsList().associateBy { it.id }
    val sym = currentSettings().currencySymbol
    val out = mutableListOf<Accounting.Expense>()
    db.bankQueries.movesBetween(from, to).executeAsList().filter { it.kind == Banks.EXPENSE && it.status == Banks.OK }.forEach { m ->
        out += Accounting.Expense(Accounting.BANK, m.id, m.createdAt, m.note, if (withDetail) "Banco · " + (accounts[m.accountId]?.let { Banks.short(it) } ?: "") else "", -m.amount, m.category)
    }
    db.bankQueries.settlesBetween(from, to).executeAsList().forEach { st ->
        val detail = if (!withDetail) "" else listOfNotNull(
            "Comisión ${Money.format(st.fee, sym)}", "ITBIS ${Money.format(st.feeTax, sym)}".takeIf { st.feeTax > 0 }, "retención ${Money.format(st.retention, sym)}".takeIf { st.retention > 0 },
        ).joinToString(" · ")
        out += Accounting.Expense(Accounting.SETTLE, st.id, st.createdAt, "Depósito de ${st.processor.ifBlank { "las tarjetas" }} (${st.count} cobros)", detail,
            st.fee + st.feeTax + st.retention, st.category.ifBlank { Banks.CARD_FEES })
    }
    return out
}

/** Las hojas del Excel para el contador. [which]: resumen, ventas, gastos (606), diario, cuentas, caja, inventario. */
suspend fun Repository.accountantSheets(year: Int, month: Int, which: Set<String>): List<Pair<String, List<List<String>>>> {
    val (from, to) = Accounting.range(year, month)
    val m = accountingMonth(year, month)
    val h = holdings()
    fun n(c: Long) = String.format(java.util.Locale.US, "%.2f", c / 100.0)
    val sheets = mutableListOf<Pair<String, List<List<String>>>>()
    val s = currentSettings()
    if ("resumen" in which) sheets += "Resumen" to buildList {
        add(listOf(s.businessName, Accounting.monthName(year, month)))
        add(listOf("", ""))
        add(listOf("Ventas (sin ITBIS)", n(m.sales))); add(listOf("Costo de lo vendido", n(m.cost))); add(listOf("Ganancia bruta", n(m.gross)))
        if (m.otherIncome != 0L) add(listOf("Otros ingresos (intereses de préstamos a clientes)", n(m.otherIncome)))
        m.byCategory().forEach { (c, a) -> add(listOf("Gasto: " + c.ifBlank { "sin clasificar" }, n(a))) }
        add(listOf("Total de gastos", n(m.totalExpenses))); add(listOf("Ganancia del mes", n(m.profit)))
        add(listOf("", ""))
        add(listOf("ITBIS cobrado en ventas", n(m.itbisSales))); add(listOf("ITBIS pagado en compras (606)", n(m.itbisPurchases))); add(listOf("ITBIS a pagar (estimado)", n(m.itbisToPay)))
        add(listOf("", ""))
        add(listOf("Efectivo en caja (hoy)", n(h.cash))); add(listOf("Inventario al costo (hoy)", n(h.inventory)))
        add(listOf("Cuentas por cobrar (hoy)", n(h.receivable))); add(listOf("Cuentas por pagar, TSS y DGII (hoy)", n(h.payable)))
    }
    withContext(platform.io) {
        if ("ventas" in which) sheets += "Ventas" to listOf(listOf("Fecha", "Venta", "Cliente", "Sin ITBIS", "ITBIS", "Total", "Forma de pago", "Estado")) +
            db.saleQueries.selectBetween(from, to).executeAsList().sortedBy { it.createdAt }.map {
                listOf(Time.date(it.createdAt), "#${it.number}", it.clientName, n(it.total - it.tax), n(it.tax), n(it.total), it.paymentMethod, if (it.status == SaleStatus.VOID) "Anulada" else "")
            }
        if ("cuentas" in which) {
            sheets += "Por cobrar" to listOf(listOf("Venta", "Fecha", "Cliente", "Total", "Debe", "Vence")) +
                db.saleQueries.receivables().executeAsList().map {
                    listOf("#${it.number}", Time.date(it.createdAt), it.clientName, n(it.total), n(it.balance), it.dueAt?.let { d -> Time.date(d) } ?: "")
                } +
                // Deudas sin venta del negocio (las personales no van al contador).
                db.debtQueries.listOpen().executeAsList().filter { !Debts.isPersonal(it.kind) }.map { d ->
                    val next = Debts.Row(d, db.debtQueries.paysOf(d.id).executeAsList(), Time.local(Time.now()).date).next
                    listOf(Debts.kindLabel(d.kind) + (d.reason.takeIf { d.kind == Debts.OLD && it.isNotBlank() }?.let { " · $it" } ?: ""), runCatching { RepairDeposits.dmy(LocalDate.parse(d.sinceOn)) }.getOrDefault(d.sinceOn), d.clientName, n(d.total), n(d.balance),
                        next?.let { RepairDeposits.dmy(it.c.due) } ?: "")
                }
            sheets += "Por pagar" to listOf(listOf("Fecha", "Suplidor", "Concepto", "Documento", "Monto", "Debe", "Vence")) +
                db.payableQueries.openAll().executeAsList().map {
                    listOf(Time.date(it.createdAt), it.supplierName, it.concept, it.docNumber, n(it.amount), n(it.balance), it.dueAt?.let { d -> Time.date(d) } ?: "")
                }
            val period = "$year-${month.toString().padStart(2, '0')}"
            sheets += "TSS y DGII" to listOf(listOf("Mes", "Concepto", "De la nómina", "Retenido a empleados", "Del patrono", "Pagado", "Debe", "Vence")) +
                govDuesSync().filter { it.period == period || it.left > 0 }.sortedWith(compareBy({ it.period }, { Gov.kinds.indexOf(it.kind) })).map {
                    listOf(Gov.periodName(it.period), Gov.label(it.kind), n(it.owed), n(it.employee), n(it.employer), n(it.paid), n(it.left), Gov.due(it.period, it.kind).let { d -> "${d.dayOfMonth}/${d.monthNumber}/${d.year}" })
                }
        }
        if ("caja" in which) sheets += "Caja" to listOf(listOf("Fecha", "Tipo", "Monto", "Detalle", "Categoría", "Usuario")) +
            db.cashSessionQueries.movesBetween(from, to).executeAsList().filter { it.ref != Debts.OWNER_CASH }.map {
                listOf(Time.dateTime(it.createdAt), CashMoveType.label(it.type), n(it.amount), it.note, it.category, it.userName)
            }
        if ("inventario" in which) sheets += "Inventario" to listOf(listOf("Código", "Producto", "Existencia", "Unidad", "Costo", "Valor al costo")) +
            db.productQueries.selectActive().executeAsList().filter { it.trackStock == 1L && it.isService == 0L }.map {
                listOf(it.code, it.name, it.stock.toString(), it.unit, n(it.cost), n(Math.round(it.stock.coerceAtLeast(0.0) * it.cost)))
            }
    }
    if ("gastos" in which) {
        val rows = runCatching { dgiiMonth(year, month).rows }.getOrDefault(emptyList())
        sheets += "Compras y gastos (606)" to listOf(listOf("Fecha", "Suplidor", "RNC", "NCF", "Servicios", "Bienes", "ITBIS", "Total")) +
            rows.map { listOf(Time.date(it.date), it.name, it.rnc, it.ncf, n(it.services), n(it.goods), n(it.itbis), n(it.total)) }
        sheets += "Gastos del mes" to listOf(listOf("Fecha", "Gasto", "De dónde", "Categoría", "Monto")) +
            m.expenses.map { listOf(Time.date(it.date), it.text, it.detail, it.category.ifBlank { "Sin clasificar" }, n(it.amount)) }
    }
    // Cierre del año: el balance, los resultados mes por mes, los equipos, los préstamos y los retiros del año del mes elegido.
    if ("cierre" in which) sheets += YearEnd.sheets(yearReport(year), s.businessName)
    if ("diario" in which) {
        val j = journal(year, month)
        sheets += "Libro diario" to listOf(listOf("Fecha", "Cuenta", "Detalle", "Débito", "Crédito")) +
            j.map { listOf(if (it.detail.isNotEmpty() || it.debit > 0) Time.date(it.date) else "", it.account, it.detail, if (it.debit > 0) n(it.debit) else "", if (it.credit > 0) n(it.credit) else "") } +
            listOf(listOf("", "", "Totales del mes", n(j.sumOf { it.debit }), n(j.sumOf { it.credit })))
    }
    return sheets
}
