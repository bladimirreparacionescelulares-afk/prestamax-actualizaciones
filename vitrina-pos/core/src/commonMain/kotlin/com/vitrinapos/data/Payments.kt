package com.vitrinapos.data

/** Cobros en línea con tarjeta: proveedores, estados y reglas del depósito de las reservas. */
object Payments {
    // Proveedores. PRACTICE simula todo (nada se cobra) para probar antes de conectar una cuenta.
    const val PRACTICE = "PRACTICE"
    const val AZUL = "AZUL"
    const val CARDNET = "CARDNET"
    val providers = listOf(AZUL, CARDNET, PRACTICE)
    fun providerName(p: String) = when (p) { AZUL -> "Azul"; CARDNET -> "CardNET"; PRACTICE -> "Práctica"; else -> p }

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

    /** El proveedor con que se cobran los depósitos (null = no se cobran). */
    fun depositProvider(s: AppSettings): String? = s.payDepositProvider.takeIf { s.payDeposit && ready(s, it) }
}
