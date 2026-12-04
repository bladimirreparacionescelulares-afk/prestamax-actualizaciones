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
    fun kindName(k: String) = when (k) { DEPOSIT -> "Depósito de reserva"; RENEWAL -> "Renovación"; LINK -> "Enlace de pago"; else -> k }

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

    /** Cuentas conectadas, como las ve la app: "AZUL:REAL:0035;CARDNET:TEST:1234" (nunca las claves). */
    data class Account(val provider: String, val env: String, val hint: String)
    fun parseAccounts(s: String): List<Account> = s.split(';').mapNotNull { e ->
        val p = e.split(':'); if (p.size < 2 || p[0].isBlank()) null else Account(p[0], p[1], p.getOrElse(2) { "" })
    }
    fun formatAccounts(l: List<Account>) = l.joinToString(";") { "${it.provider}:${it.env}:${it.hint}" }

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
}
