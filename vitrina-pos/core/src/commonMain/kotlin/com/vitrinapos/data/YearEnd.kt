package com.vitrinapos.data

import kotlinx.datetime.LocalDate

/**
 * Cierre del año (68): lo que pide la DGII y el banco una vez al año, armado con lo que ya está en Vitrina.
 * Los equipos del negocio y su desgaste, los préstamos, lo que el dueño saca para él, el balance general al 31 de
 * diciembre, la ayuda para la declaración (IR-1 o IR-2) y cerrar el año para que nadie cambie lo de ese año.
 *
 * Aquí solo están las cuentas (sin base de datos), para probarlas solas.
 */
object YearEnd {
    // ---------------- Equipos del negocio (activos fijos) ----------------

    /**
     * Categorías de la DGII (Ley 11-92, Código Tributario, art. 287): el por ciento que se desgasta cada año.
     * 1: edificios (5 %); 2: computadoras, muebles y equipos de oficina y vehículos livianos (25 %); 3: los demás equipos y
     * maquinaria (15 %).
     */
    fun ratePct(category: Int): Int = when (category) { 1 -> 5; 2 -> 25; else -> 15 }

    /** Un tipo de equipo con su nombre fácil y la categoría de la DGII que le toca. */
    data class Kind(val key: String, val label: String, val category: Int, val icon: String)

    val kinds = listOf(
        Kind("computadoras", "Computadoras y equipos de oficina", 2, "💻"),
        Kind("muebles", "Muebles, vitrinas y estantes", 2, "🗄"),
        Kind("vehiculo", "Carro, motor o camioneta", 2, "🚗"),
        Kind("maquinas", "Aires, máquinas y otros equipos", 3, "❄️"),
        Kind("herramientas", "Herramientas del taller", 3, "🔧"),
        Kind("local", "Local o edificio", 1, "🏢"),
    )

    fun kind(key: String): Kind = kinds.firstOrNull { it.key == key } ?: kinds.first()

    /** "Se desgasta 25 % al año · categoría 2 de la DGII". */
    fun rateText(category: Int) = "Se desgasta ${ratePct(category)} % al año · categoría $category de la DGII"

    /**
     * Lo que vale un equipo al terminar [year]: lo que costó menos el desgaste de cada año, sobre lo que le queda
     * (saldo decreciente). El año en que se compró cuenta completo. Antes de comprarlo, o si ya se vendió o se botó, 0.
     */
    fun valueAt(cost: Long, boughtYear: Int, category: Int, year: Int, disposedYear: Int? = null): Long {
        if (year < boughtYear) return 0
        if (disposedYear != null && disposedYear <= year) return 0
        var v = cost
        val r = ratePct(category)
        repeat(year - boughtYear + 1) { v = Math.round(v * (100 - r) / 100.0) }
        return v
    }

    /** El desgaste de [year]: lo que bajó su valor ese año (cuenta como gasto). */
    fun wearIn(cost: Long, boughtYear: Int, category: Int, year: Int, disposedYear: Int? = null): Long {
        if (year < boughtYear) return 0
        if (disposedYear != null && disposedYear <= year) return 0
        val before = if (year == boughtYear) cost else valueAt(cost, boughtYear, category, year - 1)
        return before - valueAt(cost, boughtYear, category, year)
    }

    fun yearOf(iso: String): Int = runCatching { LocalDate.parse(iso).year }.getOrDefault(0)

    fun wearIn(a: com.vitrinapos.db.Asset, year: Int) = wearIn(a.cost, yearOf(a.boughtOn), a.category.toInt(), year, a.disposedOn?.let(::yearOf))
    fun valueAt(a: com.vitrinapos.db.Asset, year: Int) = valueAt(a.cost, yearOf(a.boughtOn), a.category.toInt(), year, a.disposedOn?.let(::yearOf))

    // ---------------- Préstamos ----------------

    /** De una cuota: lo que es interés (un mes de la tasa anual sobre lo que se debe) y lo que baja la deuda. */
    fun split(balance: Long, ratePct: Double, installment: Long): Pair<Long, Long> {
        val interest = if (ratePct > 0) Math.round(balance * ratePct / 1200.0).coerceAtMost(installment) else 0L
        val capital = (installment - interest).coerceIn(0, balance.coerceAtLeast(0))
        return interest to capital
    }

    /** Cuántas cuotas faltan (null si con esa cuota la deuda no baja). */
    fun installmentsLeft(balance: Long, ratePct: Double, installment: Long): Int? {
        if (balance <= 0) return 0
        if (installment <= 0) return null
        if (ratePct <= 0) return ((balance + installment - 1) / installment).toInt()
        val i = ratePct / 1200.0
        val x = 1 - i * balance / installment
        if (x <= 0) return null
        return Math.ceil(-Math.log(x) / Math.log(1 + i) - 1e-9).toInt()
    }

    /** La próxima cuota (día [dueDay] del mes; si hoy ya pasó, la del mes que viene). */
    fun nextDue(dueDay: Int, today: LocalDate): LocalDate? {
        if (dueDay !in 1..31) return null
        fun on(y: Int, m: Int): LocalDate { val last = lastDay(y, m); return LocalDate(y, m, minOf(dueDay, last)) }
        val here = on(today.year, today.monthNumber)
        if (here >= today) return here
        return if (today.monthNumber == 12) on(today.year + 1, 1) else on(today.year, today.monthNumber + 1)
    }

    private fun lastDay(y: Int, m: Int): Int = when (m) { 2 -> if ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0) 29 else 28; 4, 6, 9, 11 -> 30; else -> 31 }

    const val INTEREST = "Intereses"

    // ---------------- Impuesto sobre la renta ----------------

    /**
     * Escala anual del impuesto sobre la renta de las personas físicas (IR-1), en centavos. Es la que publica la DGII
     * (vigente para el año 2026; se ajusta por inflación: si cambia, se cambia solo aquí).
     *  - Hasta RD$416,220.00: exento.
     *  - De RD$416,220.01 a RD$624,329.00: 15 % del excedente de RD$416,220.01.
     *  - De RD$624,329.01 a RD$867,123.00: RD$31,216.00 más el 20 % del excedente de RD$624,329.01.
     *  - Más de RD$867,123.01: RD$79,776.00 más el 25 % del excedente de RD$867,123.01.
     */
    object Ir1Scale {
        const val YEAR = 2026
        const val EXEMPT = 41_622_000L
        const val TOP_15 = 62_432_900L
        const val TOP_20 = 86_712_300L
        const val BASE_20 = 3_121_600L
        const val BASE_25 = 7_977_600L
    }

    /** Lo que paga una empresa (IR-2): el 27 % de la ganancia. */
    const val IR2_PCT = 27.0

    /** El impuesto estimado de una persona física por la ganancia del año. */
    fun ir1(income: Long): Long = with(Ir1Scale) {
        when {
            income <= EXEMPT -> 0
            income <= TOP_15 -> Math.round((income - EXEMPT) * 0.15)
            income <= TOP_20 -> BASE_20 + Math.round((income - TOP_15) * 0.20)
            else -> BASE_25 + Math.round((income - TOP_20) * 0.25)
        }
    }

    fun ir2(income: Long): Long = if (income <= 0) 0 else Math.round(income * IR2_PCT / 100.0)

    const val PERSON = "IR1"
    const val COMPANY = "IR2"

    // ---------------- El año en números y el balance ----------------

    /** Lo del año: ventas sin ITBIS, costo, gastos (con los intereses), desgaste de los equipos y lo que sacó el dueño. */
    data class Numbers(
        val year: Int, val sales: Long, val cost: Long, val expenses: Long, val interest: Long, val wear: Long, val draws: Long,
        /** Meses (1..12) con ventas o gastos anotados. */
        val activeMonths: Set<Int> = emptySet(),
        /** Otros ingresos: el interés cobrado de los préstamos del negocio a clientes (deudas sin venta). */
        val otherIncome: Long = 0,
    ) {
        val gross get() = sales - cost
        /**
         * La ganancia del año: las ventas menos lo que costó lo vendido, más los otros ingresos, menos los gastos y el desgaste.
         * Los retiros no la bajan.
         */
        val profit get() = sales - cost + otherIncome - expenses - wear
    }

    /** El balance general al 31 de diciembre. [opening] null = no se escribió: se calcula para que cuadre. */
    data class Balance(
        val cashAndBanks: Long, val receivable: Long, val inventory: Long, val equipment: Long,
        val payables: Long, val loans: Long, val taxes: Long,
        val opening: Long?, val profit: Long, val draws: Long,
    ) {
        val assets get() = cashAndBanks + receivable + inventory + equipment
        val liabilities get() = payables + loans + taxes
        /** Lo que tenías al empezar: el que se escribió o el que hace que cuadre. */
        val start get() = opening ?: (assets - liabilities - profit + draws)
        val startComputed get() = opening == null
        val capital get() = start + profit - draws
        /** Lo que no cuadra (activos − pasivos − capital). */
        val diff get() = assets - liabilities - capital
        /** Cuadra si la diferencia es menos de un peso. */
        val balances get() = kotlin.math.abs(diff) < 100
    }

    // ---------------- Cerrar el año ----------------

    fun lockedText(year: Int) = "El año $year está cerrado. Corrígelo con una nota en ${year + 1} o pide al dueño que lo reabra."

    /** El año que se está cerrando: en enero, el que acaba de terminar; si no, el de ahora. */
    fun suggestedYear(today: LocalDate): Int = if (today.monthNumber == 1) today.year - 1 else today.year

    /** El conteo del inventario que vale como el del 31 de diciembre: del 25 de diciembre al 10 de enero. */
    fun countWindow(year: Int): Pair<Long, Long> = Time.startOfDay(LocalDate(year, 12, 25)) to Time.startOfDay(LocalDate(year + 1, 1, 11))

    fun yearRange(year: Int): Pair<Long, Long> = Time.startOfDay(LocalDate(year, 1, 1)) to Time.startOfDay(LocalDate(year + 1, 1, 1))

    /** Cuándo vence la declaración: IR-1 el 31 de marzo; IR-2, 120 días después del cierre (30 de abril). */
    fun dueText(kind: String, year: Int, long: Boolean = false) =
        if (kind == COMPANY) (if (long) "Vence 120 días después del cierre (30 de abril de ${year + 1})" else "la declaración vence el 30 de abril")
        else (if (long) "Vence el 31 de marzo de ${year + 1}" else "la declaración vence el 31 de marzo")

    /** Pesos redondos (los centavos no cambian nada en un resumen del año): 2531250 → "RD$25,313". */
    fun pesos(cents: Long, sym: String): String = Money.whole(Math.round(cents / 100.0) * 100, sym)

    /** Sin símbolo: "3,840,000". */
    fun plain(cents: Long): String = pesos(cents, "")

    // ---------------- Por año, en la configuración ("2026:150000;2025:0"): anticipos y lo que tenías al empezar ----------------

    fun perYear(stored: String): Map<Int, Long> = stored.split(';').mapNotNull { p ->
        val (y, v) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        (y.trim().toIntOrNull() ?: return@mapNotNull null) to (v.trim().toLongOrNull() ?: return@mapNotNull null)
    }.toMap()

    /** Pone (o con null quita) el valor de [year]. */
    fun withYear(stored: String, year: Int, cents: Long?): String =
        (perYear(stored) - year + (if (cents != null) mapOf(year to cents.coerceAtLeast(0)) else emptyMap())).entries.sortedByDescending { it.key }.joinToString(";") { "${it.key}:${it.value}" }

    // ---------------- Red del local ----------------

    fun needsNewPrincipal(op: Op): Boolean = op is Op.SaveAsset || op is Op.DeleteAsset || op is Op.SaveLoan || op is Op.DeleteLoan ||
        op is Op.PayLoan || op is Op.VoidLoanPayment || op is Op.AddOwnerDraw || op is Op.VoidOwnerDraw || op is Op.CloseYear || op is Op.ReopenYear

    fun oldPrincipalText(name: String) =
        "El equipo principal ($name) tiene una versión vieja: actualízalo para anotar equipos, préstamos, retiros y el cierre del año"

    /** De dónde sale el dinero de una cuota o un retiro. */
    const val CASH = "CASH"
    const val BANK = "BANK"
    const val OTHER = "OTHER"
    fun sourceLabel(s: String) = when (s) { CASH -> "de la caja"; BANK -> "del banco"; else -> "por fuera" }
}

/** Un equipo con lo que vale al terminar el año y su desgaste de ese año. */
class AssetRow(val a: com.vitrinapos.db.Asset, val value: Long, val wear: Long) {
    val kind get() = YearEnd.kind(a.kind)
}

/** Un préstamo con lo que se debe al terminar el año (o hoy), las cuotas que faltan, la próxima y sus pagos. */
class LoanRow(val l: com.vitrinapos.db.Loan, val balance: Long, val left: Int?, val next: LocalDate?, val pays: List<com.vitrinapos.db.LoanPayment>)

/** Todo lo del cierre de un año, para la pantalla, el Excel y la hoja para imprimir. */
class YearReport(
    val year: Int,
    val numbers: YearEnd.Numbers,
    val months: List<Accounting.Month>,
    val balance: YearEnd.Balance,
    val assets: List<AssetRow>,
    val loans: List<LoanRow>,
    val draws: List<com.vitrinapos.db.OwnerDraw>,
    /** El conteo del inventario del 31 de diciembre (del 25 de diciembre al 10 de enero). */
    val count: com.vitrinapos.db.StockCount?,
    val close: com.vitrinapos.db.YearClose?,
    /** El año todavía no ha terminado (efectivo, bancos y lo que te deben son los de hoy). */
    val current: Boolean,
    val kind: String,
    /** Los anticipos que escribió el dueño (null = todavía no). */
    val advances: Long?,
) {
    val closed get() = close?.closedAt != null && close.reopenedAt == null
    val tax get() = if (kind == YearEnd.COMPANY) YearEnd.ir2(numbers.profit) else YearEnd.ir1(numbers.profit)
    /** Meses que cuentan: del primero con movimiento hasta diciembre (si el año no ha terminado, faltan los que vienen). */
    val monthsExpected: Int get() = numbers.activeMonths.minOrNull()?.let { 13 - it } ?: 12
    val monthsDone: Int get() = numbers.activeMonths.size

    /** Los 7 pasos: si cada uno está hecho. */
    val steps: List<Boolean> get() = listOf(
        monthsDone > 0 && monthsDone >= monthsExpected,
        assets.isNotEmpty(),
        loans.isNotEmpty() || draws.isNotEmpty(),
        count != null,
        balance.balances,
        advances != null,
        closed,
    )
    val missing get() = steps.count { !it }
}

/** Los meses del año (hasta el de hoy si el año no ha terminado). */
suspend fun Repository.yearMonths(year: Int, now: Long = Time.now()): List<Accounting.Month> {
    val today = Time.local(now).date
    val last = when { year < today.year -> 12; year == today.year -> today.monthNumber; else -> 0 }
    return (1..last).map { accountingMonth(year, it) }
}

suspend fun Repository.yearReport(year: Int, now: Long = Time.now()): YearReport {
    val months = yearMonths(year, now)
    val h = holdings()
    val s = currentSettings()
    return kotlinx.coroutines.withContext(platform.io) {
        val (from, to) = YearEnd.yearRange(year)
        val today = Time.local(now).date
        val current = year >= today.year
        val assets = db.yearEndQueries.assets().executeAsList().filter { YearEnd.yearOf(it.boughtOn) <= year }
            .map { AssetRow(it, YearEnd.valueAt(it, year), YearEnd.wearIn(it, year)) }
        val until = if (current) Long.MAX_VALUE else to
        val loans = db.yearEndQueries.loans().executeAsList().filter { YearEnd.yearOf(it.startOn) <= year }.map { l ->
            val bal = loanBalanceSync(l.id, until)
            LoanRow(l, bal, YearEnd.installmentsLeft(bal, l.rate, l.installment), YearEnd.nextDue(l.dueDay.toInt(), today).takeIf { bal > 0 },
                db.yearEndQueries.loanPays(l.id).executeAsList())
        }
        val draws = db.yearEndQueries.drawsBetween(from, to).executeAsList()
        val interest = months.sumOf { m -> m.expenses.filter { it.source == Accounting.LOAN }.sumOf { it.amount } }
        val numbers = YearEnd.Numbers(
            year, months.sumOf { it.sales }, months.sumOf { it.cost }, months.sumOf { it.totalExpenses }, interest,
            assets.sumOf { it.wear }, draws.sumOf { it.amount },
            months.filter { it.count > 0 || it.expenses.isNotEmpty() }.map { it.month }.toSet(),
            otherIncome = months.sumOf { it.otherIncome },
        )
        val (c1, c2) = YearEnd.countWindow(year)
        val count = db.yearEndQueries.countsBetween(c1, c2).executeAsList().firstOrNull()
        // Efectivo y bancos: los bancos con lo que pasó hasta el 31 de diciembre; la caja, lo que hay hoy en las cajas abiertas.
        val banks = db.bankQueries.accounts().executeAsList()
        val moves = db.yearEndQueries.bankUntil(until).executeAsList().associate { it.accountId to it.amount }
        val bankTotal = banks.sumOf { it.opening + (moves[it.id] ?: 0L) }
        val inventory = if (!current && count != null) db.yearEndQueries.countValue(count.id).executeAsOne() else h.inventory
        val payables = db.payableQueries.openAll().executeAsList().sumOf { it.balance }
        val gov = govDuesSync().sumOf { it.left }
        val itbis = months.firstOrNull { it.month == 12 }?.itbisToPay?.coerceAtLeast(0) ?: 0L
        val balance = YearEnd.Balance(
            cashAndBanks = h.cash + bankTotal, receivable = h.receivable, inventory = inventory, equipment = assets.sumOf { it.value },
            payables = payables, loans = loans.sumOf { it.balance.coerceAtLeast(0) }, taxes = gov + itbis,
            opening = YearEnd.perYear(s.openingCapital)[year], profit = numbers.profit, draws = numbers.draws,
        )
        YearReport(year, numbers, months, balance, assets, loans, draws, count, db.yearEndQueries.closeGet(year.toLong()).executeAsOneOrNull(),
            current, s.taxpayerKind, YearEnd.perYear(s.taxAdvances)[year])
    }
}

/** Las hojas del Excel del cierre del año: balance, resultados (mes por mes), equipos, préstamos y retiros. */
fun YearEnd.sheets(r: YearReport, businessName: String): List<Pair<String, List<List<String>>>> {
    fun n(c: Long) = String.format(java.util.Locale.US, "%.2f", c / 100.0)
    val b = r.balance
    val nm = r.numbers
    val balance = buildList {
        add(listOf(businessName, "Balance general al 31 de diciembre de ${r.year}"))
        add(listOf("", ""))
        add(listOf("ACTIVOS", "")); add(listOf("Efectivo y bancos", n(b.cashAndBanks))); add(listOf("Cuentas por cobrar", n(b.receivable)))
        add(listOf("Inventario al costo", n(b.inventory))); add(listOf("Equipos (valor en libros)", n(b.equipment))); add(listOf("Total de activos", n(b.assets)))
        add(listOf("", ""))
        add(listOf("PASIVOS", "")); add(listOf("Suplidores y cuentas por pagar", n(b.payables))); add(listOf("Préstamos", n(b.loans)))
        add(listOf("ITBIS, TSS e IR-3 por pagar", n(b.taxes))); add(listOf("Total de pasivos", n(b.liabilities)))
        add(listOf("", ""))
        add(listOf("CAPITAL", "")); add(listOf("Capital al empezar" + if (b.startComputed) " (calculado)" else "", n(b.start)))
        add(listOf("Ganancia del año", n(b.profit))); add(listOf("Retiros del dueño", n(-b.draws))); add(listOf("Total de capital", n(b.capital)))
        add(listOf("", ""))
        add(listOf(if (b.balances) "Cuadra: activos = pasivos + capital" else "No cuadra por", if (b.balances) "" else n(b.diff)))
        if (r.current) add(listOf("Nota: el efectivo, los bancos y lo que te deben son los de hoy (el año no ha terminado).", ""))
    }
    val results = buildList {
        add(listOf("Mes", "Ventas (sin ITBIS)", "Costo de lo vendido", "Gastos", "Ganancia"))
        r.months.forEach { m -> add(listOf(Accounting.monthName(m.year, m.month), n(m.sales), n(m.cost), n(m.totalExpenses), n(m.profit))) }
        if (nm.otherIncome != 0L) add(listOf("Otros ingresos (intereses de préstamos a clientes)", "", "", "", n(nm.otherIncome)))
        add(listOf("Total", n(nm.sales), n(nm.cost), n(nm.expenses), n(nm.sales - nm.cost + nm.otherIncome - nm.expenses)))
        add(listOf("Desgaste de equipos", "", "", n(nm.wear), n(-nm.wear)))
        add(listOf("Ganancia del año", "", "", "", n(nm.profit)))
        add(listOf("Intereses de préstamos (ya en gastos)", "", "", n(nm.interest), ""))
    }
    val assets = listOf(listOf("Equipo", "Tipo", "Categoría DGII", "Por ciento", "Comprado", "Costo (sin ITBIS)", "Desgaste ${r.year}", "Valor al 31/12/${r.year}")) +
        r.assets.map { listOf(it.a.name, it.kind.label, it.a.category.toString(), "${YearEnd.ratePct(it.a.category.toInt())} %", it.a.boughtOn, n(it.a.cost), n(it.wear), n(it.value)) }
    val loans = listOf(listOf("Préstamo", "Desde", "Lo que se debía", "Tasa anual", "Cuota", "Día de pago", "Debe al 31/12/${r.year}")) +
        r.loans.map { listOf(it.l.lender, it.l.startOn, n(it.l.principal), if (it.l.rate > 0) "${it.l.rate} %" else "", n(it.l.installment), if (it.l.dueDay > 0) it.l.dueDay.toString() else "", n(it.balance)) } +
        listOf(listOf("")) + listOf(listOf("Cuota pagada", "Préstamo", "Interés (gasto)", "Capital", "De dónde")) +
        r.loans.flatMap { lr -> lr.pays.filter { it.status == Banks.OK && Time.local(it.paidAt).date.year == r.year }.map { p ->
            listOf(Time.date(p.paidAt), lr.l.lender, n(p.interest), n(p.capital), YearEnd.sourceLabel(p.source))
        } }
    val draws = listOf(listOf("Fecha", "De dónde", "Nota", "Monto")) +
        r.draws.sortedBy { it.drawnAt }.map { listOf(Time.date(it.drawnAt), YearEnd.sourceLabel(it.source), it.note, n(it.amount)) } +
        listOf(listOf("", "", "Total retirado", n(nm.draws)))
    return listOf("Balance" to balance, "Resultados del año" to results, "Equipos" to assets, "Préstamos" to loans, "Retiros del dueño" to draws)
}
