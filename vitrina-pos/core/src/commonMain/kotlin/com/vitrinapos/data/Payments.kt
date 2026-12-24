package com.vitrinapos.data

/** Cobros en línea con tarjeta: proveedores, estados y reglas del depósito de las reservas. */
object Payments {
    // Proveedores. PRACTICE simula todo (nada se cobra) para probar antes de conectar una cuenta.
    const val PRACTICE = "PRACTICE"
    const val AZUL = "AZUL"
    const val CARDNET = "CARDNET"
    /** PayPal: cobra en dólares con la tasa del negocio. */
    const val PAYPAL = "PAYPAL"
    val providers = listOf(AZUL, CARDNET, PAYPAL, PRACTICE)
    /** Los que cobran tarjeta en pesos (PayPal va aparte, como "También PayPal"). */
    val cardProviders = listOf(AZUL, CARDNET, PRACTICE)
    fun providerName(p: String) = when (p) { AZUL -> "Azul"; CARDNET -> "CardNET"; PAYPAL -> "PayPal"; PRACTICE -> "Práctica"; else -> p }

    // Qué se cobra.
    const val DEPOSIT = "DEPOSIT"
    const val RENEWAL = "RENEWAL"
    const val LINK = "LINK"
    /** Vitrina Pedidos (83): "Tarjeta ahora", el pedido que el cliente paga al pedir en la app. */
    const val SHOP = "SHOP"
    fun kindName(k: String) = when (k) { DEPOSIT -> "Depósito de reserva"; RENEWAL -> "Renovación"; LINK -> "Enlace de pago"; SHOP -> "Pedido de la app"; else -> k }

    // Estados.
    const val PENDING = "PENDING"
    const val APPROVED = "APPROVED"
    const val DECLINED = "DECLINED"
    const val EXPIRED = "EXPIRED"
    /** El cliente canceló a tiempo: hay que devolverle el depósito. */
    const val TO_REFUND = "TO_REFUND"
    const val REFUNDED = "REFUNDED"
    fun statusName(s: String) = when (s) {
        PENDING -> "Esperando pago"; APPROVED -> "Aprobado"; DECLINED -> "Rechazado"; EXPIRED -> "No se completó"
        TO_REFUND -> "Por devolver"; REFUNDED -> "Devuelto"; else -> s
    }

    /** Minutos que una reserva guarda su hora mientras el cliente paga. */
    const val HOLD_MINUTES = 20L

    /** Depósito de una reserva: un porcentaje del total, nunca menos que el mínimo ni más que el total. */
    fun deposit(total: Long, pct: Int, min: Long): Long {
        if (total <= 0) return 0
        val byPct = Math.round(total * pct.coerceIn(0, 100) / 100.0)
        return maxOf(byPct, min).coerceAtMost(total)
    }

    /**
     * Cuentas conectadas, como las ve la app: "AZUL:REAL:0035;CARDNET:TEST:1234" (nunca las claves).
     * [vault] (":V" al final): la cuenta puede cobrar con la tarjeta guardada sin que el cliente esté (Azul con su API:
     * Auth1, Auth2 y certificado). Las apps de antes leen solo los tres primeros datos.
     */
    data class Account(val provider: String, val env: String, val hint: String, val vault: Boolean = false)
    fun parseAccounts(s: String): List<Account> = s.split(';').mapNotNull { e ->
        val p = e.split(':'); if (p.size < 2 || p[0].isBlank()) null else Account(p[0], p[1], p.getOrElse(2) { "" }, p.getOrElse(3) { "" } == "V")
    }
    fun formatAccounts(l: List<Account>) = l.joinToString(";") { "${it.provider}:${it.env}:${it.hint}" + if (it.vault) ":V" else "" }

    /** ¿Se puede cobrar con [provider] en este negocio? */
    fun ready(s: AppSettings, provider: String) = if (provider == PRACTICE) s.payPractice else parseAccounts(s.payAccounts).any { it.provider == provider }

    /** El proveedor de tarjeta de los enlaces de pago (null = sin tarjeta). */
    fun linkProvider(s: AppSettings): String? = s.payLinkProvider.takeIf { s.payLink && it in cardProviders && ready(s, it) }

    /** ¿Se puede cobrar con PayPal? (cuenta conectada o la práctica, y la tasa puesta). */
    fun paypalReady(s: AppSettings) = s.payPaypalRate > 0 && (ready(s, PAYPAL) || s.payPractice)
    /** ¿Los depósitos y los enlaces ofrecen PayPal? */
    fun depositPaypal(s: AppSettings) = s.payDeposit && s.payDepositPaypal && paypalReady(s)
    fun linkPaypal(s: AppSettings) = s.payLink && s.payLinkPaypal && paypalReady(s)
    /** ¿Se cobran depósitos / enlaces en línea (con tarjeta, con PayPal o con los dos)? */
    fun depositOn(s: AppSettings) = depositProvider(s) != null || depositPaypal(s)
    fun linksOn(s: AppSettings) = linkProvider(s) != null || linkPaypal(s)
    /** Pesos → dólares (centavos) con la tasa del negocio. */
    fun usd(amount: Long, rate: Long): Long = if (rate <= 0) 0 else Math.round(amount * 100.0 / rate)

    // Enlaces de pago: a qué se aplica lo pagado.
    /** A la cuenta por cobrar del cliente (se anota el abono solo). */
    const val TO_RECEIVABLE = "RECEIVABLE"
    /** Adelanto de una cotización (se descuenta al venderla). */
    const val TO_QUOTE = "QUOTE"
    /** Venta a distancia u otro cobro (queda pagado para descontarlo al registrar la venta). */
    const val TO_SALE = "SALE"
    /** Fiados de equipos (88): "Pagar mi cuota" en la página del cliente (va a las cuotas de su fiado). */
    const val TO_FIADO = "FIADO"
    // Estados del enlace (VENCIDO se calcula con la fecha).
    const val LINK_OPEN = "OPEN"
    const val LINK_PAID = "PAID"
    const val LINK_CANCELLED = "CANCELLED"
    /** Estado que se muestra: abierto, pagado, anulado o vencido. */
    fun linkState(status: String, expiresAt: Long, now: Long) = if (status == LINK_OPEN && expiresAt < now) "EXPIRED" else status
    fun linkStateName(st: String) = when (st) { LINK_OPEN -> "Esperando pago"; LINK_PAID -> "Pagado"; LINK_CANCELLED -> "Anulado"; else -> "Vencido" }

    /** El mensaje de WhatsApp con el enlace. */
    fun linkMessage(client: String, amount: String, business: String, concept: String, url: String): String {
        val first = client.trim().split(' ').firstOrNull().orEmpty()
        return (if (first.isNotBlank()) "Hola $first, te" else "Te") + " comparto el enlace para pagar $amount a $business" +
            (if (concept.isNotBlank()) " ($concept)" else "") + ". Puedes pagar con tarjeta, es seguro:\n$url"
    }

    /** El proveedor con que se cobran los depósitos (null = no se cobran). */
    fun depositProvider(s: AppSettings): String? = s.payDepositProvider.takeIf { s.payDeposit && it in cardProviders && ready(s, it) }

    // ---------- Membresías que se cobran solas (Cobros 2 · Parte B) ----------

    /** "Equipo" de las ventas que registra la nube sola (renovaciones cobradas en línea): no tiene caja. */
    const val CLOUD_DEVICE = "nube-cobros"
    /** Qué membresía: lavadero o centro de masajes. */
    const val AUTO_WASH = "WASH"
    const val AUTO_SPA = "SPA"
    // Cómo va el cobro automático de una membresía (columna state de autoPay).
    const val AUTO_OK = ""
    const val AUTO_FAILED = "FAILED"
    const val AUTO_OFF = "OFF"
    const val AUTO_EXPIRED_CARD = "EXPIRED_CARD"
    const val AUTO_PENDING_SALE = "PENDING_SALE"
    const val AUTO_UNSURE = "UNSURE"
    /** Se cobró en modo práctica: no hubo venta, ni factura, ni dinero, y la membresía no cambió (como la práctica del plan). */
    const val AUTO_PRACTICE = "PRACTICE"
    const val AUTO_PRACTICE_NOTE = "Cobro de práctica: no se registró venta ni factura"
    /** Días después del vencimiento en que se intenta cobrar: el mismo día, a los 2 y a los 4 (igual que el plan de Vitrina POS). */
    val AUTO_RETRY_DAYS = listOf(0, 2, 4)
    /** Días que vale el enlace para guardar la tarjeta. */
    const val AUTO_LINK_DAYS = 7

    /**
     * Con qué se puede cobrar solo con la tarjeta guardada: Azul con su API (Auth1, Auth2 y certificado), PayPal (con la tasa
     * del dólar puesta) y la práctica. CardNET no guarda tarjetas.
     */
    fun autoProviders(s: AppSettings): List<String> = buildList {
        val acc = parseAccounts(s.payAccounts)
        if (acc.any { it.provider == AZUL && it.vault }) add(AZUL)
        if (acc.any { it.provider == PAYPAL } && s.payPaypalRate > 0) add(PAYPAL)
        if (s.payPractice) add(PRACTICE)
    }
    /** La tarjeta que se ofrece para guardar: Azul si tiene su API; si no, la práctica (null = solo PayPal o nada). */
    fun autoCardProvider(s: AppSettings): String? = autoProviders(s).firstOrNull { it == AZUL } ?: autoProviders(s).firstOrNull { it == PRACTICE }
    /** ¿El negocio cobra membresías solas? (el interruptor encendido y una forma de cobrar lista). */
    fun autoOn(s: AppSettings) = s.payAutoMembers && autoProviders(s).isNotEmpty()

    /** "Visa ••1177", "PayPal an••@gmail.com". */
    fun cardLabel(brand: String, last4: String) = if (brand == "PayPal") "PayPal" + (if (last4.isNotBlank()) " $last4" else "") else "$brand ••$last4"
    /** "AAAAMM" → "08/28". */
    fun expiresText(yyyymm: String) = if (yyyymm.length == 6) yyyymm.drop(4) + "/" + yyyymm.substring(2, 4) else ""
    /** ¿La tarjeta ya no sirve en [at]? Vale hasta el último día de su mes. */
    fun cardExpired(yyyymm: String, at: Long): Boolean {
        if (yyyymm.length != 6) return false
        val y = yyyymm.take(4).toIntOrNull() ?: return false
        val m = yyyymm.drop(4).toIntOrNull() ?: return false
        val d = Time.local(at).date
        return d.year > y || (d.year == y && d.monthNumber > m)
    }

    /**
     * El texto que acepta el cliente al guardar su tarjeta (se guarda tal cual, con la fecha y su IP). La primera oración es el
     * título de la casilla. [paypal] = la página también ofrece PayPal.
     */
    fun autoConsent(business: String, plan: String, paypal: Boolean = false) =
        "Guardar mi tarjeta para renovar sola cada mes. " +
            "Autorizo a $business a cobrar el precio de mi membresía $plan el día que vence, cada mes, con la tarjeta" +
            (if (paypal) " o la cuenta de PayPal" else "") + " que use hoy, hasta que pida quitarla. Si el cobro no pasa, me avisan."

    /** El mensaje de WhatsApp con el enlace para guardar la tarjeta. */
    fun autoLinkMessage(client: String, business: String, plan: String, url: String): String {
        val first = client.trim().split(' ').firstOrNull().orEmpty()
        return (if (first.isNotBlank()) "Hola $first, te" else "Te") + " comparto el enlace para que tu membresía $plan de $business " +
            "se renueve sola cada mes con tu tarjeta. Es seguro: la tarjeta la recibe el banco, no el negocio.\n$url"
    }
}
