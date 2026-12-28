package com.vitrinapos.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Fiados de equipos (88): la tienda de celulares le fía un equipo a un cliente y se lo cobra en cuotas.
 *
 * No es un sistema de dinero aparte: el equipo se vende con una **venta a crédito** de siempre (sale del inventario como
 * cualquier venta, con su comprobante como cualquier venta a crédito). El inicial es su abono inicial y cada cuota es un
 * abono a esa venta, así que el fiado sale en Por cobrar y lo cobrado entra a la caja, a los bancos y a los reportes como
 * cualquier cobro. El interés va en la venta como una línea exenta ("Financiamiento"), de modo que lo que debe la venta es
 * justo la suma de las cuotas. El recargo por atraso se cobra aparte, como una venta pequeña "Recargo por atraso".
 *
 * Aquí están las cuentas (sin base de datos, para probarlas solas): las fechas de las cuotas (semanal con su día, quincenal
 * 15 y 30, mensual con su día), el interés simple, el redondeo a pesos (la última cuota se queda con la diferencia), el
 * recargo por los días de atraso, cómo se reparte un cobro (primero el recargo, después la cuota más vieja), los textos de
 * WhatsApp, del correo y del contrato, el enlace firmado de la página del cliente y los permisos.
 *
 * Fase 2 (bloqueo automático con Samsung Knox Guard): cada fiado guarda [Fiados.lockFields]; aquí no se llama a nadie.
 */
object Fiados {
    // Estado del fiado.
    const val ACTIVE = "ACTIVO"
    const val PAID = "SALDADO"
    const val CANCELLED = "ANULADO"
    /** Mejoras (90): el negocio recuperó el equipo por falta de pago (lo que quedó se cobra en Por cobrar o se perdonó). */
    const val RECOVERED = "RECUPERADO"

    // Cada cuánto paga.
    const val WEEKLY = "S"
    const val BIWEEKLY = "Q"
    const val MONTHLY = "M"
    val freqs = listOf(WEEKLY, BIWEEKLY, MONTHLY)

    const val MAX_CUOTAS = 104

    // La marca (la etiqueta debajo del dibujito del equipo).
    const val SAMSUNG = "SAMSUNG"
    const val IPHONE = "IPHONE"
    const val OTHER = "OTRO"

    // Bloqueo automático (Fase 2): lo que guarda cada fiado.
    const val LOCK_NONE = "none"
    const val LOCK_REMINDER = "reminder"
    const val LOCK_LOCKED = "locked"
    const val LOCK_RELEASED = "released"
    const val PROVIDER_KNOX = "knox"
    /** lockProvider, lockDeviceId, lockState y lockLog: lo único que necesitará el adaptador de la Fase 2. */
    val lockFields = listOf("lockProvider", "lockDeviceId", "lockState", "lockLog")

    // El comprobante de transferencia que sube el cliente.
    const val PROOF_PENDING = "PENDIENTE"
    const val PROOF_OK = "APROBADO"
    const val PROOF_NO = "RECHAZADO"

    // El tipo de cada línea del historial ("hora\ttipo\ttexto").
    const val EV_NOTE = "nota"
    const val EV_WHATSAPP = "whatsapp"
    const val EV_EMAIL = "correo"
    const val EV_PAY = "cobro"

    /** "F-0012". */
    fun code(number: Long) = "F-" + number.toString().padStart(4, '0')

    /** Lee "F-0012", "f12" o "12". */
    fun parseCode(text: String): Long? = Regex("""^(?i)\s*F?-?\s*0*(\d{1,7})\s*$""").find(text)?.groupValues?.get(1)?.toLongOrNull()

    fun brandOf(name: String): String {
        val n = name.lowercase()
        return when {
            "iphone" in n || "apple" in n -> IPHONE
            "samsung" in n || "galaxy" in n -> SAMSUNG
            else -> OTHER
        }
    }

    /** Lo que dice la etiqueta debajo del equipo. */
    fun brandLabel(b: String) = when (b) { SAMSUNG -> "SAMSUNG"; IPHONE -> "iPHONE"; else -> "EQUIPO" }

    // ---------------- Lo que se configura (Configuración → Fiados de equipos) ----------------

    @Serializable
    data class Config(
        /** Interés: % de lo financiado (simple, una sola vez por todo el plan). */
        val rate: Double = 10.0,
        /** Recargo por día de atraso (centavos) y los días de gracia antes de empezar a contarlo. */
        val lateFee: Long = 5_000,
        val graceDays: Int = 1,
        val freq: String = WEEKLY,
        /** Día de la semana de las cuotas semanales (1 = lunes … 7 = domingo). */
        val weekday: Int = 5,
        /** Día del mes de las cuotas mensuales (0 = el día de hoy). */
        val monthDay: Int = 0,
        /** Las tarjetas rápidas de cuántas cuotas. */
        val counts: List<Int> = listOf(8, 12, 16),
        // Recordatorios automáticos (cada uno se enciende o se apaga).
        val remindBefore: Boolean = true,
        val remindDay: Boolean = true,
        val remindLate: Boolean = true,
        val lateEvery: Int = 2,
        val receiptMail: Boolean = true,
        /** La página del cliente: "Pagué por transferencia" (con la foto del comprobante) y a dónde transferir. */
        val transfer: Boolean = true,
        val transferInfo: String = "",
        /** Las cláusulas del contrato (una por línea; {recargo} y {gracia} se llenan solos). */
        val clauses: String = DEFAULT_CLAUSES,
        /**
         * Saldar antes: si el cliente paga todo lo que falta de una vez, se le rebaja [earlyPct] % (25, 50 o 100) del interés
         * que todavía no ha vencido (ver [interestLeft]). Apagado de entrada: el contrato dice que el interés no se rebaja.
         */
        val earlyDiscount: Boolean = false,
        val earlyPct: Int = 50,
        /** La hora (del negocio, de 6 a. m. a 9 p. m.) a la que salen los recordatorios por correo de cada día. */
        val remindHour: Int = 9,
        // ---------- Mejoras (90) ----------
        /** "Revisar al cliente antes de fiar": su historial con el negocio y la etiqueta Buen pagador / Cuidado / No fiar. */
        val checkClient: Boolean = true,
        /** "No fiar" si tiene un fiado atrasado más de estos días (o si se le recuperó un equipo). */
        val noLateDays: Int = 7,
        /** "Cuidado" si pagó a tiempo menos de este % de sus cuotas o si alguna vez se atrasó más de [carefulDays] días. */
        val carefulPct: Int = 80,
        val carefulDays: Int = 15,
        /** Inicial mínima y cuotas máximas por tipo de equipo (la primera que cuadra manda). Vacía = sin límites, como antes. */
        val rules: List<DeviceRule> = emptyList(),
        /** Comisión del vendedor: % del precio de lo que se llevó (sin el interés), se gana al saldarse. 0 = apagado. */
        val commissionPct: Double = 0.0,
        /** El valor con que vuelve un equipo recuperado: % del precio según cómo esté (bueno, regular, dañado). */
        val recoverPcts: List<Int> = listOf(60, 40, 10),
        /** El resumen de cada día para el dueño (a la hora de los recordatorios): por correo y, si quiere, por WhatsApp. */
        val dailySummary: Boolean = false,
        val summaryWhatsApp: Boolean = false,
        val summaryPhone: String = "",
    )

    /**
     * Una regla por tipo de equipo. [brand]: IPHONE (todas las de marca Apple), SAMSUNG, "" (cualquiera: "Los demás") o un
     * texto que debe tener el nombre ("Redmi"). [fromPrice]: desde qué precio del equipo cuenta (0 = cualquiera).
     * [minDownPct]: la inicial mínima (% del precio); [maxCuotas]: cuántas cuotas como mucho (0 = sin límite).
     */
    @Serializable
    data class DeviceRule(val brand: String = "", val fromPrice: Long = 0, val minDownPct: Int = 0, val maxCuotas: Int = 0)

    /** Lo que se puede rebajar al saldar antes: 25, 50 o 100 % del interés que falta. */
    val earlyPcts = listOf(25, 50, 100)

    /** Las horas que se pueden elegir para los recordatorios (6:00 a. m. a 9:00 p. m.). */
    val remindHours = 6..21

    /** "9:00 a. m.", "12:00 p. m.", "3:00 p. m.". */
    fun hourText(h: Int): String {
        val x = h.coerceIn(0, 23)
        val twelve = if (x % 12 == 0) 12 else x % 12
        return "$twelve:00 " + if (x < 12) "a. m." else "p. m."
    }

    val DEFAULT_CLAUSES = listOf(
        "El equipo es del negocio hasta el pago de la última cuota.",
        "Los recordatorios llegan por WhatsApp y por correo.",
        "Si una cuota se atrasa, se cobra un recargo de {recargo} por cada día de atraso{gracia}.",
        EARLY_CLAUSE,
        "Si el equipo se devuelve o se anula el fiado, el negocio decide si devuelve lo pagado, según lo acordado.",
        "(Fase 2, cuando se active) Si hay atraso, el equipo puede mostrar avisos y limitarse; las llamadas de emergencia siempre funcionan y nunca se borran tus datos. Al pagar, se libera solo.",
    ).joinToString("\n")

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Las claves en la configuración del negocio: el interruptor del módulo y lo de [Config]. Van aparte de [AppSettings]
     * (se guardan solas con saveFiadoConf y el panel enciende el módulo; ver la nota en AppSettings) y se leen con
     * Repository.fiadoConf.
     */
    const val MOD_KEY = "modFiados"
    const val CFG_KEY = "fiados"

    /** El módulo encendido y lo que se configuró. */
    data class Conf(val on: Boolean = false, val cfg: Config = Config())

    fun conf(values: Map<String, String>): Conf = Conf(values[MOD_KEY] == "true", parse(values[CFG_KEY].orEmpty()))

    /**
     * Si la fila sale en Configuración → Módulos ([BusinessFeatures.offered]): en las tiendas de celulares, los talleres, "Otro"
     * y sin tipo elegido; si ya hay fiados (lo que se usa nunca se esconde, y así se puede apagar en cualquier tipo); o si el
     * panel lo activó como módulo extra. Encendido de otro tipo (un celulares que pasó a spa) sin fiados ya no la saca.
     */
    fun rowShown(businessType: String, on: Boolean, used: Boolean, extras: Collection<String>? = null): Boolean =
        BusinessFeatures.offered(FeatureCtx(AppSettings().copy(businessType = businessType), fiadosOn = on, extras = extras,
            used = if (used) setOf(Feature.FIADOS) else emptySet()), Feature.FIADOS)
    fun parse(text: String): Config = if (text.isBlank()) Config() else runCatching { json.decodeFromString(Config.serializer(), text) }.getOrDefault(Config()).let(::clean)
    fun encode(c: Config): String = json.encodeToString(Config.serializer(), clean(c))

    private fun clean(c: Config) = c.copy(
        rate = c.rate.coerceIn(0.0, 100.0), lateFee = c.lateFee.coerceIn(0, 100_000_000), graceDays = c.graceDays.coerceIn(0, 30),
        freq = c.freq.takeIf { it in freqs } ?: WEEKLY, weekday = c.weekday.coerceIn(1, 7), monthDay = c.monthDay.coerceIn(0, 31),
        counts = c.counts.filter { it in 1..MAX_CUOTAS }.distinct().take(4).ifEmpty { listOf(8, 12, 16) }, lateEvery = c.lateEvery.coerceIn(1, 30),
        clauses = c.clauses.take(4_000), transferInfo = c.transferInfo.trim().take(300),
        earlyPct = c.earlyPct.takeIf { it in earlyPcts } ?: 50, remindHour = c.remindHour.coerceIn(remindHours.first, remindHours.last),
        noLateDays = c.noLateDays.coerceIn(0, 120), carefulPct = c.carefulPct.coerceIn(0, 100), carefulDays = c.carefulDays.coerceIn(0, 365),
        rules = c.rules.take(20).map { it.copy(brand = it.brand.trim().take(30), fromPrice = it.fromPrice.coerceIn(0, 100_000_000_00), minDownPct = it.minDownPct.coerceIn(0, 99),
            maxCuotas = it.maxCuotas.coerceIn(0, MAX_CUOTAS)) },
        commissionPct = if (c.commissionPct.isNaN()) 0.0 else c.commissionPct.coerceIn(0.0, 50.0),
        recoverPcts = (c.recoverPcts + listOf(60, 40, 10)).take(3).map { it.coerceIn(0, 100) },
        summaryPhone = c.summaryPhone.filter { it.isDigit() || it == '+' }.take(20),
    )

    // ---------------- Reglas por tipo de equipo (90) ----------------

    /** ¿Esta regla es para este equipo? Por la marca (o un texto del nombre) y desde qué precio. */
    fun ruleMatches(rule: DeviceRule, device: String, price: Long): Boolean {
        val b = rule.brand.trim()
        val brandOk = when {
            b.isEmpty() -> true
            b == IPHONE || b == SAMSUNG -> brandOf(device) == b
            else -> device.lowercase().contains(b.lowercase())
        }
        return brandOk && price >= rule.fromPrice
    }

    /** La regla del equipo: la primera que cuadra (null = sin límites). */
    fun ruleFor(rules: List<DeviceRule>, device: String, price: Long): DeviceRule? = rules.firstOrNull { ruleMatches(it, device, price) }

    /** "iPhone (todas las de marca Apple)", "Samsung de RD$30,000 o más", "Los demás". */
    fun ruleLabel(r: DeviceRule, sym: String): String {
        val b = r.brand.trim()
        val name = when {
            b == IPHONE -> "iPhone (todas las de marca Apple)"
            b == SAMSUNG -> "Samsung"
            b.isEmpty() -> if (r.fromPrice > 0) "Cualquier equipo" else "Los demás"
            else -> "\"$b\""
        }
        return name + if (r.fromPrice > 0) " de ${Money.whole(r.fromPrice, sym)} o más" else ""
    }

    /** "iPhone" / "Samsung" / "Los demás": el nombre corto para el aviso del paso de las cuotas. */
    fun ruleShort(r: DeviceRule): String = when (val b = r.brand.trim()) { IPHONE -> "iPhone"; SAMSUNG -> "Samsung"; "" -> "Este equipo"; else -> b }

    /** La inicial mínima en pesos (redondeada hacia arriba a pesos enteros). */
    fun minDown(r: DeviceRule, price: Long): Long = if (r.minDownPct <= 0) 0 else ((price * r.minDownPct + 9_999) / 10_000) * 100

    /** Lo que no cumple la regla (null = cumple): la inicial y las cuotas. */
    fun ruleProblem(r: DeviceRule?, price: Long, down: Long, count: Int, sym: String): String? {
        if (r == null) return null
        val min = minDown(r, price)
        return when {
            down < min -> "La inicial mínima es ${r.minDownPct} % (${Money.whole(min, sym)})"
            r.maxCuotas > 0 && count > r.maxCuotas -> "Son ${r.maxCuotas} cuotas como mucho"
            else -> null
        }
    }

    /** El aviso del paso de las cuotas: "iPhone: inicial mínima 40 % (RD$18,000) y máximo 12 cuotas." */
    fun ruleBanner(r: DeviceRule, price: Long, sym: String): String = ruleShort(r) + ": " + listOfNotNull(
        if (r.minDownPct > 0) "inicial mínima ${r.minDownPct} % (${Money.whole(minDown(r, price), sym)})" else null,
        if (r.maxCuotas > 0) "máximo ${r.maxCuotas} cuotas" else null,
    ).ifEmpty { listOf("sin límites") }.joinToString(" y ") + "."

    // ---------------- Revisar al cliente (90) ----------------

    enum class Risk(val label: String, val icon: String) { GOOD("Buen pagador", "👍"), CAREFUL("Cuidado", "⚠"), NO("No fiar", "⛔"), NEW("Cliente nuevo", "🆕") }

    /**
     * El historial de un cliente con el negocio: fiados de antes (saldados, recuperados, anulados), cuotas pagadas a tiempo
     * (dentro de sus días de gracia), el peor atraso (también el de ahora), el fiado activo más atrasado y la etiqueta.
     */
    data class History(
        val settled: Int, val recovered: Int, val cancelled: Int, val paidCuotas: Int, val onTime: Int, val worstDelay: Int,
        val activeCode: String?, val activeLate: Int, val active: Int, val risk: Risk, val reason: String,
    ) {
        val onTimePct: Int get() = if (paidCuotas == 0) 100 else onTime * 100 / paidCuotas
        val past: Int get() = settled + recovered + cancelled
    }

    fun history(rows: List<Row>, cfg: Config): History {
        var paid = 0; var onTime = 0; var worst = 0
        for (r in rows) {
            r.cuotas.forEachIndexed { i, c ->
                val on = r.payoff.getOrNull(i)
                if (on != null) {
                    paid++
                    val d = c.due.daysUntil(on)
                    if (d <= r.f.graceDays.toInt()) onTime++
                    worst = maxOf(worst, d)
                } else if (r.active && c.due < r.today) worst = maxOf(worst, c.due.daysUntil(r.today))
            }
        }
        val act = rows.filter { it.active }
        val late = act.maxByOrNull { it.lateDays }
        val settled = rows.count { it.f.status == PAID }
        val recovered = rows.count { it.f.status == RECOVERED }
        val cancelled = rows.count { it.f.status == CANCELLED }
        val pct = if (paid == 0) 100 else onTime * 100 / paid
        val lateDays = late?.lateDays ?: 0
        val (risk, why) = when {
            lateDays > cfg.noLateDays -> Risk.NO to "No se puede hacer un fiado nuevo mientras tenga uno atrasado."
            recovered > 0 -> Risk.NO to "Se le recuperó un equipo por falta de pago."
            rows.isEmpty() -> Risk.NEW to "No tiene fiados con nosotros todavía."
            lateDays > 0 -> Risk.CAREFUL to "Tiene una cuota atrasada ahora."
            paid > 0 && pct < cfg.carefulPct -> Risk.CAREFUL to "Pagó a tiempo solo el $pct % de sus cuotas."
            worst > cfg.carefulDays -> Risk.CAREFUL to "Se atrasó $worst días una vez."
            else -> Risk.GOOD to "Paga a tiempo."
        }
        return History(settled, recovered, cancelled, paid, onTime, worst, late?.takeIf { it.lateDays > 0 }?.code ?: act.firstOrNull()?.code,
            lateDays, act.size, risk, why)
    }

    /** "2 saldados", "1 saldado · 1 recuperado", "Ninguno". */
    fun pastText(h: History): String = listOfNotNull(
        h.settled.takeIf { it > 0 }?.let { "$it ${if (it == 1) "saldado" else "saldados"}" },
        h.recovered.takeIf { it > 0 }?.let { "$it ${if (it == 1) "recuperado" else "recuperados"}" },
        h.cancelled.takeIf { it > 0 }?.let { "$it ${if (it == 1) "anulado" else "anulados"}" },
    ).ifEmpty { listOf("Ninguno") }.joinToString(" · ")

    // ---------------- Varios productos, comisión y equipo recuperado (90) ----------------

    /** Un producto de más del fiado (lo que va en [com.vitrinapos.db.Fiado.extras]). */
    data class Extra(val name: String, val qty: Double, val amount: Long)

    fun encodeExtras(list: List<Extra>): String = list.joinToString("\n") { "${it.name.replace('|', '/').replace('\n', ' ').take(80)}|${it.qty}|${it.amount}" }
    fun extras(s: String): List<Extra> = s.lines().mapNotNull { l ->
        val p = l.split('|'); if (p.size < 3) null else Extra(p[0], p[1].toDoubleOrNull() ?: 1.0, p[2].toLongOrNull() ?: return@mapNotNull null)
    }

    /** La comisión del vendedor: [pct] % de [price] (el precio de lo que se llevó, sin el interés), en pesos redondos. */
    fun commissionOf(price: Long, pct: Double): Long = if (pct <= 0 || price <= 0) 0 else Math.round(price * pct / 100.0 / 100.0) * 100

    const val GOOD_COND = "BUENO"
    const val FAIR_COND = "REGULAR"
    const val DAMAGED_COND = "DANADO"
    val conditions = listOf(GOOD_COND, FAIR_COND, DAMAGED_COND)
    fun conditionName(c: String) = when (c) { GOOD_COND -> "Bueno"; FAIR_COND -> "Regular"; else -> "Dañado" }

    /** El valor de entrada de un equipo recuperado: el % de su precio según cómo esté (en pesos redondos). */
    fun recoverValue(price: Long, condition: String, cfg: Config): Long {
        val pct = cfg.recoverPcts.getOrElse(conditions.indexOf(condition).coerceAtLeast(0)) { 0 }
        return Math.round(price * pct / 100.0 / 100.0) * 100
    }

    /** Las cuentas de recuperar: lo que debía (cuotas y recargo), lo que baja el equipo (hasta lo que faltaba) y lo que queda. */
    data class Recover(val owed: Long, val value: Long, val left: Long)

    fun recoverMath(r: Row, value: Long): Recover {
        val v = value.coerceIn(0, r.balance)
        return Recover(r.owed, v, (r.owed - v).coerceAtLeast(0))
    }

    /** El motivo de lo que se perdona al recuperar (así se ve en los reportes de devoluciones). */
    const val FORGIVE_REASON = "Perdonado al recuperar el equipo"
    const val RECOVER_REASON = "Equipo recuperado"

    // ---------------- Ruta de cobro (90) ----------------

    /** Los de la ruta de hoy: los activos con algo que vence ya (o recargo); primero los atrasados, después por dirección. */
    fun route(rows: List<Row>, address: (Row) -> String): List<Row> =
        rows.filter { it.active && (it.dueNow > 0 || it.feesDue > 0) }
            .sortedWith(compareBy<Row> { if (it.lateDays > 0) 0 else 1 }.thenBy { address(it).trim().lowercase().ifBlank { "\uFFFF" } }.thenBy { it.f.clientName.lowercase() })

    /** Lo que se cobra en la visita: lo que vence ya y el recargo. */
    fun routeAmount(r: Row): Long = r.dueNow + r.feesDue

    /** El enlace del mapa para una dirección (Google Maps; en Android abre la app de mapas). */
    fun mapsUrl(address: String): String = "https://www.google.com/maps/search/?api=1&query=" + java.net.URLEncoder.encode(address.trim(), "UTF-8").replace("+", "%20")

    // ---------------- Resumen del día para el dueño (90) ----------------

    data class Daily(
        val todayCount: Int, val todayAmount: Long, val lateCount: Int, val lateAmount: Long,
        val yesterdayCount: Int, val yesterdayAmount: Long, val onlineToCheck: Int, val proofs: Int,
    )

    /** El correo del resumen. */
    fun dailyText(d: Daily, business: String, day: LocalDate, sym: String): String = buildString {
        append("📱 Fiados · ${DatePick.dayShort(day)}\n$business\n\n")
        append("Vencen hoy: ${d.todayCount} · ${Money.whole(d.todayAmount, sym)}\n")
        append("Atrasados: ${d.lateCount} · ${Money.whole(d.lateAmount, sym)}\n")
        append("Cobrado ayer: ${Money.whole(d.yesterdayAmount, sym)} (${d.yesterdayCount} ${if (d.yesterdayCount == 1) "cobro" else "cobros"})\n")
        append("Pagos en línea por revisar: ${d.onlineToCheck}\n")
        append("Comprobantes de transferencia por aprobar: ${d.proofs}\n")
    }

    // ---------------- Fechas de las cuotas ----------------

    private val weekdays = listOf("lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo")
    fun weekdayName(d: Int) = weekdays[(d - 1).coerceIn(0, 6)]

    /** El último día del mes de [d]. */
    private fun lastDay(y: Int, m: Int): Int = LocalDate(y, m, 1).plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1)).dayOfMonth

    /** El día [day] del mes (o el último, si el mes es más corto). */
    private fun dayOf(y: Int, m: Int, day: Int) = LocalDate(y, m, day.coerceIn(1, lastDay(y, m)))

    /** "15 y 30": el 15 y el 30 de cada mes (el último día en febrero). */
    private fun biweeklyOnOrAfter(d: LocalDate): LocalDate {
        val fifteen = LocalDate(d.year, d.monthNumber, 15)
        val thirty = dayOf(d.year, d.monthNumber, 30)
        return when {
            d <= fifteen -> fifteen
            d <= thirty -> thirty
            else -> d.plus(DatePeriod(months = 1)).let { LocalDate(it.year, it.monthNumber, 15) }
        }
    }

    /**
     * La primera cuota que se sugiere: semanal, el primer [day] (día de la semana) que esté a 4 días o más de hoy; quincenal,
     * el 15 o el 30 que esté a 7 días o más; mensual, el día [day] del mes (0 = el de hoy) que esté a 15 días o más.
     */
    fun firstDue(today: LocalDate, freq: String, day: Int): LocalDate = when (freq) {
        WEEKLY -> {
            var d = today.plus(DatePeriod(days = 4))
            while (d.dayOfWeek.isoDayNumber != day.coerceIn(1, 7)) d = d.plus(DatePeriod(days = 1))
            d
        }
        BIWEEKLY -> biweeklyOnOrAfter(today.plus(DatePeriod(days = 7)))
        else -> {
            val dd = if (day in 1..31) day else today.dayOfMonth
            val min = today.plus(DatePeriod(days = 15))
            var d = dayOf(min.year, min.monthNumber, dd)
            if (d < min) d.plus(DatePeriod(months = 1)).let { d = dayOf(it.year, it.monthNumber, dd) }
            d
        }
    }

    /** Las fechas de [count] cuotas desde [first]: cada 7 días, el 15 y el 30, o el mismo día de cada mes ([day]; 0 = el de [first]). */
    fun dueDates(first: LocalDate, freq: String, day: Int, count: Int): List<LocalDate> {
        val out = ArrayList<LocalDate>(count)
        var d = first
        val monthDay = if (day in 1..31) day else first.dayOfMonth
        for (i in 0 until count) {
            out += d
            d = when (freq) {
                WEEKLY -> d.plus(DatePeriod(days = 7))
                BIWEEKLY -> biweeklyOnOrAfter(d.plus(DatePeriod(days = 1)))
                else -> d.plus(DatePeriod(months = 1)).let { dayOf(it.year, it.monthNumber, monthDay) }
            }
        }
        return out
    }

    /** "cada viernes", "15 y 30", "día 3". */
    fun freqText(freq: String, day: Int): String = when (freq) {
        WEEKLY -> "cada ${weekdayName(day)}"
        BIWEEKLY -> "15 y 30"
        else -> if (day in 1..31) "día $day" else "cada mes"
    }

    fun freqName(freq: String) = when (freq) { WEEKLY -> "Semanal"; BIWEEKLY -> "Quincenal"; else -> "Mensual" }
    fun freqMany(freq: String) = when (freq) { WEEKLY -> "semanales"; BIWEEKLY -> "quincenales"; else -> "mensuales" }

    // ---------------- El plan: interés, cuotas y redondeo ----------------

    data class Plan(val price: Long, val down: Long, val financed: Long, val interest: Long, val total: Long, val cuotas: List<Debts.Cuota>, val error: String? = null) {
        val each get() = cuotas.firstOrNull()?.amount ?: 0L
        val first get() = cuotas.firstOrNull()?.due
        val last get() = cuotas.lastOrNull()?.due
        /** Lo que paga en total el cliente (inicial + cuotas). */
        val grand get() = down + total
    }

    /** El interés: el % de lo financiado, una sola vez (al centavo). */
    fun interestOf(financed: Long, rate: Double): Long = if (rate <= 0) 0 else Math.round(financed * rate / 100.0)

    /**
     * Reparte [total] en [count] cuotas en pesos redondos (sin centavos); la última se queda con la diferencia. Si así la
     * última quedara en cero o menos, todas van iguales al centavo y la última con lo que sobra.
     */
    fun split(total: Long, count: Int): List<Long> {
        if (count <= 1) return listOf(total)
        var each = Math.round(total.toDouble() / count / 100.0) * 100
        if (each <= 0 || each * (count - 1) >= total) each = total / count
        return List(count - 1) { each } + (total - each * (count - 1))
    }

    fun plan(price: Long, down: Long, rate: Double, count: Int, freq: String, day: Int, first: LocalDate?): Plan {
        fun bad(t: String) = Plan(price, down, 0, 0, 0, emptyList(), t)
        if (price <= 0) return bad("Escribe el precio del equipo")
        if (down < 0) return bad("El inicial no puede ser negativo")
        if (down >= price) return bad("El inicial cubre todo el precio: véndelo de contado")
        if (rate < 0 || rate > 100) return bad("Revisa el interés (de 0 a 100 %)")
        if (count !in 1..MAX_CUOTAS) return bad("Las cuotas van de 1 a $MAX_CUOTAS")
        if (freq !in freqs) return bad("Elige cada cuánto paga")
        val f = first ?: return bad("Elige la fecha de la primera cuota")
        val financed = price - down
        val interest = interestOf(financed, rate)
        val total = financed + interest
        val amounts = split(total, count)
        val dates = dueDates(f, freq, day, count)
        return Plan(price, down, financed, interest, total, amounts.mapIndexed { i, a -> Debts.Cuota(i + 1, dates[i], a) })
    }

    /** Las tarjetas rápidas: cuántas cuotas y de cuánto sería cada una. */
    fun quick(price: Long, down: Long, rate: Double, counts: List<Int>): List<Pair<Int, Long>> =
        if (price <= 0 || down >= price) emptyList() else counts.map { n -> n to split(price - down + interestOf(price - down, rate), n).first() }

    /** "16 cuotas semanales de RD$1,238 (la última de RD$1,230)". */
    fun cuotasText(cuotas: List<Debts.Cuota>, freq: String, sym: String): String {
        if (cuotas.isEmpty()) return ""
        if (cuotas.size == 1) return "Un solo pago de ${Money.whole(cuotas[0].amount, sym)} el ${RepairDeposits.dmy(cuotas[0].due)}"
        val each = cuotas.first().amount; val last = cuotas.last().amount
        return "${cuotas.size} cuotas ${freqMany(freq)} de ${Money.whole(each, sym)}" + if (last != each) " (la última de ${Money.whole(last, sym)})" else ""
    }

    // ---------------- Lo pagado y el recargo ----------------

    /** Un abono a la venta del fiado (el inicial también): cuándo y cuánto. */
    data class Paid(val at: Long, val amount: Long)

    /**
     * El día en que quedó pagada cada cuota (null = todavía no). [from]: lo abonado antes del plan de ahora (el inicial o, al
     * reprogramar, todo lo de antes): los abonos lo cubren primero; después van a las cuotas de la más vieja a la más nueva.
     */
    fun payoffDays(cuotas: List<Debts.Cuota>, from: Long, pays: List<Paid>): List<LocalDate?> {
        val sorted = pays.sortedBy { it.at }
        var cum = -from
        var i = 0
        val out = MutableList<LocalDate?>(cuotas.size) { null }
        var need = 0L
        for (p in sorted) {
            cum += p.amount
            while (i < cuotas.size && cum >= need + cuotas[i].amount) {
                need += cuotas[i].amount
                out[i] = Time.local(p.at).date
                i++
            }
        }
        return out
    }

    /**
     * El recargo de una cuota: [fee] por cada día de atraso después de [grace] días de gracia, contado hasta que se pagó (o
     * hasta hoy). Nunca pasa de lo que vale la cuota.
     */
    fun cuotaFee(c: Debts.Cuota, paidOn: LocalDate?, today: LocalDate, fee: Long, grace: Int): Long {
        if (fee <= 0) return 0
        val end = paidOn ?: today
        val days = c.due.daysUntil(end)
        if (days <= grace) return 0
        return (fee * (days - grace)).coerceAtMost(c.amount)
    }

    /** Los días de atraso que cuentan para el recargo (0 si está dentro de la gracia). */
    fun feeDays(due: LocalDate, end: LocalDate, grace: Int): Int = (due.daysUntil(end) - grace).coerceAtLeast(0)

    /** Lo que se cobra de un monto: primero el recargo, después las cuotas (null = pasa lo que debe). */
    data class Split(val fee: Long, val cuota: Long)

    fun allocate(amount: Long, feesDue: Long, balance: Long): Split? {
        if (amount <= 0) return null
        val fee = minOf(amount, feesDue.coerceAtLeast(0))
        val cuota = amount - fee
        if (cuota > balance) return null
        return Split(fee, cuota)
    }

    // ---------------- Saldar antes (descuento) ----------------

    /**
     * El interés que todavía no ha vencido. Regla: cada cuota lleva su parte del interés en proporción a lo que vale
     * (interés del plan ÷ total del plan); de las cuotas que faltan, solo cuentan las que vencen **después de hoy** (lo que
     * falta de ellas). Las atrasadas y la de hoy ya vencieron: su interés se paga completo. Es lo que se puede rebajar al
     * saldar antes, nunca más que el interés del plan.
     */
    fun interestLeft(r: Row): Long {
        if (!r.active || r.f.interest <= 0 || r.f.total <= 0) return 0
        val notDue = r.states.filter { it.status != Debts.Status.PAID && it.c.due > r.today }.sumOf { it.left }
        return Math.round(notDue.toDouble() * r.f.interest / r.f.total).coerceIn(0, r.f.interest)
    }

    /** El descuento por saldar antes (en pesos redondos), según la configuración: 0 si está apagado. */
    fun earlyDiscount(r: Row, cfg: Config): Long {
        if (!cfg.earlyDiscount || r.balance <= 0) return 0
        val left = interestLeft(r)
        val v = Math.round(left * cfg.earlyPct.coerceIn(0, 100) / 100.0 / 100.0) * 100
        return v.coerceIn(0, minOf(left, r.balance))
    }

    /** El texto del ejemplo en Configuración: "falta RD$1,125 de interés → se rebajan RD$563". */
    fun earlyExample(pct: Int, sym: String, interest: Long = 112_500): String =
        "Ejemplo: falta ${Money.whole(interest, sym)} de interés → se rebajan ${Money.whole(Math.round(interest * pct / 100.0 / 100.0) * 100, sym)}. El negocio puede bajar o quitar el descuento en cada caso."

    /** El motivo de la devolución de interés con que se rebaja la venta (así se reconoce en los reportes). */
    const val DISCOUNT_REASON = "Descuento por saldar antes"

    /**
     * "Pagar todo hoy" en la página del cliente (90): el enlace de pago lleva en su desglose la línea del descuento por saldar
     * antes ("Descuento por saldar antes|-56300"); al pagarse se anota como el saldar de la tienda con ese descuento.
     */
    fun payoffDiscountOf(detail: String): Long = detail.lines().firstOrNull { it.startsWith("$DISCOUNT_REASON|") }
        ?.substringAfter('|')?.toLongOrNull()?.let { -it }?.takeIf { it > 0 } ?: 0L

    // El estado de un mensaje de cliente por WhatsApp (90).
    const val MSG_NEW = "NUEVO"
    const val MSG_SEEN = "VISTO"
    const val MSG_ANSWERED = "RESPONDIDO"

    // ---------------- Pagar hoy en la página del cliente ----------------

    /** Lo que se paga hoy en línea: las cuotas que vencen ya (o la próxima), el recargo y el total. */
    data class PayToday(val lines: List<Pair<String, Long>>, val fee: Long, val feeDays: Int, val total: Long) {
        val cuotas get() = total - fee
    }

    /**
     * "A pagar hoy" en la página del cliente: las cuotas atrasadas y la de hoy (si no hay, la próxima), hasta lo que debe, y el
     * recargo de hasta hoy (las mismas reglas de la app: días de gracia, por día, nunca más que la cuota). [feeDays]: los días
     * de recargo de la cuota atrasada más vieja.
     */
    fun payToday(r: Row): PayToday {
        if (!r.active) return PayToday(emptyList(), 0, 0, 0)
        val due = r.states.filter { it.status != Debts.Status.PAID && it.c.due <= r.today }
        val pick = due.ifEmpty { listOfNotNull(r.next) }
        var left = r.balance
        val lines = pick.mapNotNull { st ->
            val a = minOf(st.left, left).takeIf { it > 0 } ?: return@mapNotNull null
            left -= a
            "Cuota ${st.c.n} · ${DatePick.dayMonth(st.c.due)}" to a
        }
        val fee = r.feesDue
        val days = r.late.firstOrNull()?.let { feeDays(it.c.due, r.today, r.f.graceDays.toInt()) } ?: 0
        return PayToday(lines, fee, days, lines.sumOf { it.second } + fee)
    }

    fun feeLabel(days: Int) = "Recargo por atraso" + if (days > 0) " ($days ${if (days == 1) "día" else "días"})" else ""

    // ---------------- Cómo va (para las pantallas, la página del cliente y los recordatorios) ----------------

    enum class Chip(val label: String) { OK("Al día"), TODAY("Vence hoy"), LATE("Atrasado"), PAID("Saldado"), CANCELLED("Anulado"), FEES("Debe recargo"), RECOVERED("Recuperado") }

    /**
     * Un fiado con lo que debe la venta, sus abonos y cómo va hoy. [balance]: lo que le falta a la venta (la suma de las cuotas
     * que faltan). [credits]: los abonos a la venta (el inicial también).
     */
    class Row(
        val f: com.vitrinapos.db.Fiado,
        val balance: Long,
        val credits: List<Paid>,
        val pays: List<com.vitrinapos.db.FiadoPay> = emptyList(),
        val proofs: List<com.vitrinapos.db.FiadoProof> = emptyList(),
        val today: LocalDate,
    ) {
        val cuotas = Debts.decode(f.cuotas)
        val planTotal = cuotas.sumOf { it.amount }
        /** Lo abonado a las cuotas del plan de ahora. */
        val paidPlan = (planTotal - balance).coerceIn(0, planTotal)
        val states = Debts.states(cuotas, paidPlan, today)
        val payoff = payoffDays(cuotas, f.planFrom, credits)
        val active get() = f.status == ACTIVE
        /** Lo que suman los recargos hasta hoy (de este plan y de los anteriores). */
        val feesAccrued: Long = f.feesCarried + if (f.status != ACTIVE) 0L else cuotas.indices.sumOf { i ->
            cuotaFee(cuotas[i], payoff[i] ?: if (states[i].status == Debts.Status.PAID) f.closedAt?.let { Time.local(it).date } ?: today else null, today, f.lateFee, f.graceDays.toInt())
        }
        val feesDue: Long = if (f.status == CANCELLED) 0 else (feesAccrued - f.feesPaid - f.feesWaived).coerceAtLeast(0)
        /** Lo que debe hoy: las cuotas que faltan y el recargo. */
        val owed get() = (if (f.status == CANCELLED) 0 else balance) + feesDue
        val next get() = states.firstOrNull { it.status != Debts.Status.PAID }
        val late get() = states.filter { it.status == Debts.Status.LATE }
        val lateDays: Int = if (!active) 0 else late.firstOrNull()?.c?.due?.daysUntil(today) ?: 0
        val paidCount get() = states.count { it.status == Debts.Status.PAID }
        val pct: Int get() = if (planTotal <= 0) 100 else ((paidPlan * 100) / planTotal).toInt()
        val pendingProofs get() = proofs.filter { it.status == PROOF_PENDING }
        val chip: Chip get() = when {
            f.status == CANCELLED -> Chip.CANCELLED
            f.status == RECOVERED -> Chip.RECOVERED
            f.status == PAID -> Chip.PAID
            lateDays > 0 -> Chip.LATE
            balance <= 0 && feesDue > 0 -> Chip.FEES
            next?.c?.due == today -> Chip.TODAY
            else -> Chip.OK
        }
        /** "1 cuota": el recargo y la cuota más vieja que falta. */
        val oneCuota get() = feesDue + (next?.left ?: 0L)
        /** Lo que vence ya (las atrasadas y la de hoy), sin el recargo. */
        val dueNow get() = states.filter { it.status == Debts.Status.LATE || (it.status != Debts.Status.PAID && it.c.due <= today) }.sumOf { it.left }
        val code get() = code(f.number)
        val firstName get() = f.clientName.trim().substringBefore(' ').ifBlank { f.clientName }
    }

    /** Lo que sale debajo del cliente en la tarjeta: "RD$1,250 cada viernes", "RD$2,800 hoy", "3 días · +RD$150 de recargo". */
    fun cardLine(r: Row, sym: String): String = when (r.chip) {
        Chip.CANCELLED -> "Anulado" + if (r.f.closeReason.isNotBlank()) " · ${r.f.closeReason}" else ""
        Chip.RECOVERED -> "Equipo recuperado" + if (r.owed > 0) " · debe ${Money.whole(r.owed, sym)}" else ""
        Chip.PAID -> "Saldado" + (r.f.closedAt?.let { " el ${DatePick.dayMonth(Time.local(it).date)}" } ?: "")
        Chip.FEES -> "Pagó las cuotas · debe ${Money.whole(r.feesDue, sym)} de recargo"
        Chip.LATE -> "${r.lateDays} ${if (r.lateDays == 1) "día" else "días"}" + if (r.feesDue > 0) " · +${Money.whole(r.feesDue, sym)} de recargo" else ""
        Chip.TODAY -> "${Money.whole(r.next?.left ?: 0, sym)} hoy"
        Chip.OK -> if (r.f.freq == WEEKLY) "${Money.whole(r.next?.left ?: 0, sym)} ${freqText(r.f.freq, r.f.freqDay.toInt())}"
            else r.next?.let { "próxima: ${DatePick.dayShort(it.c.due)}" } ?: ""
    }

    /** Atraso por tramos (reportes): 1 a 7, 8 a 30 y más de 30 días. */
    fun bucket(lateDays: Int): Int = when { lateDays <= 0 -> -1; lateDays <= 7 -> 0; lateDays <= 30 -> 1; else -> 2 }
    val bucketNames = listOf("1 a 7 días", "8 a 30 días", "Más de 30 días")

    // ---------------- Mensajes ----------------

    enum class Remind { BEFORE, DAY, LATE, GENERIC }

    /** El recordatorio (WhatsApp y correo). [link]: la página del cliente (vacío si no hay). */
    fun reminderText(kind: Remind, r: Row, business: String, sym: String, link: String = ""): String {
        val n = r.next
        val hi = "Hola ${r.firstName}"
        val body = when (kind) {
            Remind.BEFORE -> "mañana vence tu cuota ${n?.c?.n ?: ""} de ${Money.whole(n?.left ?: 0, sym)} del ${r.f.device} con $business."
            Remind.DAY -> "hoy vence tu cuota ${n?.c?.n ?: ""} de ${Money.whole(n?.left ?: 0, sym)} del ${r.f.device} con $business."
            Remind.LATE -> "tu cuota del ${r.f.device} con $business tiene ${r.lateDays} ${if (r.lateDays == 1) "día" else "días"} de atraso. " +
                "Debes ${Money.whole(r.dueNow, sym)}" + (if (r.feesDue > 0) " más ${Money.whole(r.feesDue, sym)} de recargo" else "") + "."
            Remind.GENERIC -> if (r.lateDays > 0) reminderText(Remind.LATE, r, business, sym).substringAfter(", ")
                else "te recuerdo tu próxima cuota del ${r.f.device} con $business: ${Money.whole(n?.left ?: 0, sym)} el ${n?.c?.due?.let(DatePick::dayShort) ?: ""}."
        }
        return "$hi, $body" + (if (link.isNotBlank()) " Puedes ver tus cuotas y pagar aquí: $link" else "") + " ¡Gracias!"
    }

    /** El asunto del correo del recordatorio. */
    fun reminderSubject(kind: Remind, business: String) = when (kind) {
        Remind.BEFORE -> "$business · Mañana vence tu cuota"
        Remind.DAY -> "$business · Hoy vence tu cuota"
        else -> "$business · Tu cuota está atrasada"
    }

    /** El recibo de un cobro (WhatsApp y correo). */
    fun receiptText(r: Row, business: String, amount: Long, fee: Long, at: Long, number: Long?, sym: String, left: Long): String = buildString {
        append("Recibo de pago · ${r.code}\n$business\n")
        if (number != null) append("Recibo #${number.toString().padStart(4, '0')} · ")
        append(Time.dateTime(at) + "\n")
        append("Recibimos de ${r.f.clientName}: ${Money.whole(amount, sym)}")
        if (fee > 0) append(" (${Money.whole(fee, sym)} de recargo)")
        append("\nEquipo: ${r.f.device}\n")
        append(if (left <= 0) "¡Fiado saldado! Gracias." else "Te falta: ${Money.whole(left, sym)}")
    }

    /** El mensaje con el enlace de su página. */
    fun linkMessage(r: Row, business: String, link: String) =
        "Hola ${r.firstName}, aquí puedes ver tus cuotas del ${r.f.device} con $business y pagar en línea: $link"

    // ---------------- El contrato ----------------

    /** La cláusula del recargo con los números del fiado. */
    fun fillClause(text: String, lateFee: Long, grace: Int, sym: String): String =
        text.replace("{recargo}", Money.whole(lateFee, sym)).replace("{gracia}", if (grace > 0) " después de $grace ${if (grace == 1) "día" else "días"} de gracia" else "")

    /** La cláusula de siempre de pagar antes (sin descuento). */
    const val EARLY_CLAUSE = "Si se paga antes, se paga lo que falta: el interés se acordó al firmar y no se rebaja."

    /** La misma cláusula con el descuento por saldar antes encendido. */
    fun earlyClause(pct: Int) = "Si se paga todo lo que falta antes, se rebaja el $pct % del interés que todavía no ha vencido."

    /**
     * Las cláusulas numeradas del contrato (sin las vacías; sin recargo, se quita la del recargo). [early]: el % del descuento
     * por saldar antes si está encendido (la cláusula de siempre de pagar antes dice entonces cuánto se rebaja).
     */
    fun clauses(text: String, lateFee: Long, grace: Int, sym: String, early: Int = 0): List<String> =
        text.lines().map { it.trim() }.filter { it.isNotBlank() }.filter { lateFee > 0 || "{recargo}" !in it }
            .map { if (early > 0 && it == EARLY_CLAUSE) earlyClause(early) else it }.map { fillClause(it, lateFee, grace, sym) }

    /** El % que va en el contrato: el de saldar antes si está encendido, si no 0. */
    fun earlyOf(cfg: Config) = if (cfg.earlyDiscount) cfg.earlyPct else 0

    /** Los datos de arriba del contrato: cliente, equipo, precio, plan y atraso. */
    fun contractFacts(clientName: String, doc: String, device: String, imei: String, plan: Plan, freq: String, lateFee: Long, grace: Int, rate: Double, sym: String,
                      extras: List<String> = emptyList()): List<Pair<String, String>> = listOfNotNull(
        "Cliente" to (clientName + if (doc.isNotBlank()) " · Cédula $doc" else ""),
        "Equipo" to (device + if (imei.isNotBlank()) " · IMEI $imei" else ""),
        ("También se lleva" to extras.joinToString(", ")).takeIf { extras.isNotEmpty() },
        "Precio" to ("${Money.whole(plan.price, sym)} · Inicial ${Money.whole(plan.down, sym)} · " + cuotasText(plan.cuotas, freq, sym)),
        ("Interés" to "${Debts.pct(rate)} de lo financiado (${Money.whole(plan.interest, sym)}) · Total a pagar ${Money.whole(plan.grand, sym)}").takeIf { plan.interest > 0 },
        ("Atraso" to "recargo de ${Money.whole(lateFee, sym)} por día" + if (grace > 0) " desde el día ${grace + 1}." else ".").takeIf { lateFee > 0 },
    )

    // ---------------- La página del cliente (enlace firmado) ----------------

    private fun hmac(key: String, text: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key.toByteArray(), "HmacSHA256"))
        return mac.doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun bizSig(key: String) = hmac(key, "fiado-negocio").take(10)
    fun codeSig(key: String, number: Long) = hmac(key, "fiado:" + code(number)).take(12)

    /** /fiado/<negocio>.<firma>/<F-0012>.<firma del fiado>: firmado con la llave de los enlaces (la misma del taller). */
    fun path(biz: Long, key: String, number: Long) = "/fiado/$biz.${bizSig(key)}/${code(number)}.${codeSig(key, number)}"
    fun url(base: String, biz: Long, key: String, number: Long) = base.trimEnd('/') + path(biz, key, number)

    data class Parsed(val biz: Long, val bizSig: String, val number: Long, val sig: String)

    fun parse(id: String, code: String): Parsed? {
        val b = Regex("""^(\d{1,12})\.([0-9a-f]{10})$""").find(id.trim().lowercase()) ?: return null
        val c = Regex("""^F-(\d{1,7})\.([0-9a-f]{12})$""").find(code.trim().uppercase().let { it.substringBefore('.') + "." + it.substringAfter('.').lowercase() }) ?: return null
        return Parsed(b.groupValues[1].toLongOrNull() ?: return null, b.groupValues[2], c.groupValues[1].toLongOrNull() ?: return null, c.groupValues[2])
    }

    fun valid(key: String, p: Parsed): Boolean = RepairLink.usable(key) &&
        java.security.MessageDigest.isEqual(bizSig(key).toByteArray(), p.bizSig.toByteArray()) &&
        java.security.MessageDigest.isEqual(codeSig(key, p.number).toByteArray(), p.sig.toByteArray())

    // ---------------- Red del local y permisos ----------------

    /** También el permiso de WhatsApp del cliente (89, mismo nivel: se manda solo cuando cambia). */
    fun needsNewPrincipal(op: Op): Boolean = op is Op.FiadoOp || (op is Op.SaveClient && op.waOptIn != null)

    fun oldPrincipalText(name: String) = "El equipo principal ($name) tiene una versión vieja: actualízalo para usar Fiados de equipos"

    /** Hacer, reprogramar, perdonar recargo, anular y aprobar comprobantes: quien maneja los fiados. Cobrar: quien cobra abonos. */
    fun permissionFor(op: Op.FiadoOp): List<Permission> = when (op) {
        is Op.CollectFiado -> listOf(Permission.COLLECT)
        is Op.LogFiado, is Op.SetClientMsg -> listOf(Permission.COLLECT, Permission.FIADOS)
        is Op.CancelFiado -> listOf(Permission.FIADOS)
        else -> listOf(Permission.FIADOS)
    }

    /** Lo que además hace falta: anular y devolver el equipo, también poder anular ventas. */
    fun deny(op: Op.FiadoOp, can: (Permission) -> Boolean): String? {
        if (op is Op.CancelFiado && !can(Permission.VOID_SALES)) return "No tienes permiso para anular ventas (${Permission.VOID_SALES.title})"
        if (op is Op.SaveFiado && op.down > 0 && op.downMethod == PaymentMethods.CASH && !can(Permission.SELL)) return "No tienes permiso para cobrar (${Permission.SELL.title})"
        return null
    }

    fun stamp(op: Op.FiadoOp, name: String, deviceId: String): Op.FiadoOp = when (op) {
        is Op.SaveFiado -> op.copy(user = name, deviceId = deviceId)
        is Op.CollectFiado -> op.copy(user = name, deviceId = deviceId)
        is Op.RescheduleFiado -> op.copy(user = name)
        is Op.WaiveFiadoFees -> op.copy(user = name)
        is Op.CancelFiado -> op.copy(user = name, deviceId = deviceId)
        is Op.SignFiado -> op.copy(user = name)
        is Op.LogFiado -> op.copy(user = name)
        is Op.SaveFiadoProof -> op
        is Op.DecideFiadoProof -> op.copy(user = name, deviceId = deviceId)
        is Op.SetFiadoPhotos -> op.copy(user = name)
        is Op.RecoverFiado -> op.copy(user = name, deviceId = deviceId)
        is Op.SetFiadoCollector -> op.copy(user = name)
        is Op.RefundFiadoOverpay -> op.copy(user = name, deviceId = deviceId)
        is Op.SaveClientMsg -> op
        is Op.SetClientMsg -> op.copy(user = name)
    }

    /**
     * Lo que espera en la cola sin internet: el cobro de cuotas (también con recargo: el recargo se calcula aquí con las
     * mismas reglas y su venta lleva el e-CF firmado en el equipo; sin descuento: el descuento es una nota de crédito sobre la
     * venta del fiado y pide internet) y anotar un mensaje. Hacer un fiado pide internet ([NEW_OFFLINE_TEXT]).
     */
    fun offline(op: Op.FiadoOp): Boolean = (op is Op.CollectFiado && op.discount == 0L) || op is Op.LogFiado || op is Op.SetClientMsg

    /** "Nuevo fiado" sin internet: el fiado necesita su número, el enlace del cliente y revisar al cliente en la nube. */
    const val NEW_OFFLINE_TEXT = "Necesita internet para crear el fiado (el cobro de cuotas sí funciona sin internet)"

    // ---------------- Historial ----------------

    /** Una línea más del historial ("hora\ttipo\ttexto"), las últimas 300. */
    fun addEvent(events: String, at: Long, kind: String, text: String): String =
        (events.lines().filter { it.isNotBlank() } + "$at\t$kind\t${text.replace('\n', ' ').replace('\t', ' ').take(300)}").takeLast(300).joinToString("\n")

    data class Event(val at: Long, val kind: String, val text: String)

    fun events(s: String): List<Event> = s.lines().mapNotNull { l ->
        val p = l.split('\t'); if (p.size < 3) null else Event(p[0].toLongOrNull() ?: return@mapNotNull null, p[1], p.drop(2).joinToString(" "))
    }

    /** Los mensajes que se le mandaron (WhatsApp y correo), del más nuevo al más viejo. */
    fun messages(s: String): List<Event> = events(s).filter { it.kind == EV_WHATSAPP || it.kind == EV_EMAIL }.reversed()

    /**
     * ¿Ya se le mandó hoy este recordatorio? (para no repetirlo). [tag]: "antes", "dia" o "atraso". [kind]: por correo
     * (EV_EMAIL) o por WhatsApp automático (EV_WHATSAPP; los que se mandan a mano no llevan la etiqueta).
     */
    fun remindedOn(s: String, day: LocalDate, tag: String, kind: String = EV_EMAIL): Boolean =
        events(s).any { it.kind == kind && it.text.startsWith("[$tag]") && Time.local(it.at).date == day }

    /** Qué recordatorio le toca hoy por correo (null = ninguno). */
    fun remindToday(r: Row, cfg: Config): Remind? {
        if (!r.active || r.balance <= 0) return null
        val n = r.next ?: return null
        return when {
            r.lateDays > 0 -> if (cfg.remindLate && r.lateDays % cfg.lateEvery.coerceAtLeast(1) == 0) Remind.LATE else null
            n.c.due == r.today -> if (cfg.remindDay) Remind.DAY else null
            n.c.due == r.today.plus(DatePeriod(days = 1)) -> if (cfg.remindBefore) Remind.BEFORE else null
            else -> null
        }
    }

    fun remindTag(k: Remind) = when (k) { Remind.BEFORE -> "antes"; Remind.DAY -> "dia"; else -> "atraso" }
}
