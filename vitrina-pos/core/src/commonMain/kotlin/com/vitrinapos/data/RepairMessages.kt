package com.vitrinapos.data

import com.vitrinapos.db.RepairOrder

/**
 * Mensajes de WhatsApp listos según el momento de la orden ("Avisar por WhatsApp" y "¿Le aviso por WhatsApp?" al marcar
 * listo). Nunca llevan el diagnóstico del técnico ni las notas de la orden.
 */
object RepairMessages {
    data class Option(val title: String, val text: String)

    const val READY_TITLE = "Ya está listo"

    /** Línea con el enlace de la orden ("Mira cómo va tu reparación"), separada del texto por una línea en blanco. */
    fun linkLine(link: String?): String = if (link == null) "" else "\n\n📲 Mira cómo va tu reparación: $link"

    /**
     * "Recibimos tu equipo". Con [link] (negocio en la nube): el enlace y que puede escanear el QR del recibo.
     * Sin enlace, el texto de siempre.
     */
    fun received(name: String, shop: String, dev: String, code: String, eta: String?, link: String?): String =
        if (link == null) "Hola $name, te saluda $shop. Recibimos tu $dev con la orden $code. Te avisaremos cuando esté listo." +
            (eta?.let { " Entrega estimada: $it." } ?: "")
        else "Hola $name, te saluda $shop. Recibimos tu $dev con la orden $code." + (eta?.let { " Entrega estimada: $it." } ?: "") +
            "\n\n📲 Mira cómo va tu reparación en cualquier momento:\n$link" +
            "\n\nTambién puedes escanear el código QR de tu recibo con la cámara del celular. Te avisaremos cuando esté listo."

    /** Estados de espera que son "esperando que el cliente apruebe" (el de siempre o uno propio que lo diga). */
    fun isApprovalWait(status: String): Boolean = status == RepairStatus.APPROVAL ||
        (RepairStatus.kind(status) == StatusKind.WAIT && status != RepairStatus.PARTS && RepairStatus.label(status).contains("aprob", ignoreCase = true))

    /** Estados de espera que son "esperando un repuesto" (el de siempre o uno propio que diga repuesto o pieza). */
    fun isPartsWait(status: String): Boolean = status == RepairStatus.PARTS ||
        (RepairStatus.kind(status) == StatusKind.WAIT && status != RepairStatus.APPROVAL &&
            RepairStatus.label(status).let { it.contains("repuesto", true) || it.contains("pieza", true) })

    /**
     * "Ya está listo": el saldo es lo mismo que "Debe pagar al retirar" en la ficha (piezas, servicios y mano de obra menos
     * el abono, [linesTotal]); si ya pagó todo, "Ya está pagado, solo pasa a buscarlo". La dirección del negocio si la tiene.
     */
    fun ready(s: AppSettings, r: RepairOrder, link: String? = null, linesTotal: Long? = null): String {
        val name = r.clientName.trim().split(' ').first()
        val shop = s.businessName.ifBlank { "el taller" }
        val due = r.due(linesTotal)
        val money = when {
            due.kind == RepairDue.Kind.OWES -> " Saldo pendiente: ${Money.format(due.amount, s.currencySymbol)}."
            due.kind == RepairDue.Kind.PAID && due.price > 0 -> " Ya está pagado, solo pasa a buscarlo."
            else -> ""
        }
        val where = s.address.trim().takeIf { it.isNotBlank() }?.let { " Estamos en $it." }.orEmpty()
        return "Hola $name, te saluda $shop. Tu ${r.deviceName} (orden ${r.code}) ya está listo para retirar." + money + where + " ¡Te esperamos!" + linkLine(link)
    }

    /**
     * [link]: el enlace público de la orden (null si el negocio no está en la nube o tiene la consulta apagada).
     * [linesTotal]: el total de las piezas, servicios y mano de obra de la orden (null = el presupuesto).
     * [readySince]: desde cuándo está lista (el cambio de estado; null = la fecha de la orden).
     */
    fun options(s: AppSettings, r: RepairOrder, link: String? = null, linesTotal: Long? = null, readySince: Long? = null, now: Long = Time.now()): List<Option> {
        val name = r.clientName.trim().split(' ').first()
        val shop = s.businessName.ifBlank { "el taller" }
        val sym = s.currencySymbol
        val dev = r.deviceName
        val list = mutableListOf<Option>()
        val k = RepairStatus.kind(r.status)
        val more = linkLine(link)
        val price = linesTotal?.takeIf { it > 0 } ?: r.estimate
        if (k == StatusKind.READY) list += Option(READY_TITLE, ready(s, r, link, linesTotal))
        if (k == StatusKind.NOT_REPAIRED) list += Option(
            "No se pudo reparar",
            "Hola $name, te saluda $shop. Revisamos tu $dev (orden ${r.code}) y lamentablemente no fue posible repararlo." +
                (if (r.diagnosisFee > 0) " El diagnóstico tiene un costo de ${Money.format(r.diagnosisFee, sym)}." else "") + " Puedes pasar a retirarlo.",
        )
        // Presupuesto: al terminar el diagnóstico o mientras se espera que el cliente apruebe (no mientras se espera un repuesto).
        if (r.status == RepairStatus.DIAGNOSIS || isApprovalWait(r.status)) list += Option(
            "Presupuesto para aprobar",
            "Hola $name, te saluda $shop. Ya revisamos tu $dev (orden ${r.code})." +
                (if (price > 0) " La reparación cuesta ${Money.format(price, sym)}." else "") + " ¿Nos confirmas si la hacemos?" + more,
        )
        if (isPartsWait(r.status)) list += Option(
            "Esperando repuesto",
            "Hola $name, te saluda $shop. Tu $dev (orden ${r.code}) está esperando un repuesto. Te avisamos en cuanto llegue." + more,
        )
        // Va avanzando (diagnóstico, reparación o un estado propio del taller): cómo va, con el enlace.
        if (RepairStatus.isPending(r.status) && r.status != RepairStatus.RECEIVED && !isPartsWait(r.status) && !isApprovalWait(r.status)) list += Option(
            "Cómo va",
            "Hola $name, te saluda $shop. Tu $dev (orden ${r.code}) está: ${RepairStatus.label(r.status).lowercase()}. Te avisaremos cuando esté listo." + more,
        )
        val waiting = r.daysReady(readySince, now)
        if (RepairStatus.isReady(r.status) && waiting >= RepairInfo.REMIND_DAYS) list += Option(
            "Recordatorio para retirar",
            "Hola $name, te saluda $shop. Tu $dev (orden ${r.code}) lleva $waiting días esperando que lo retires." +
                // Con los días de abandonado en 0 (apagado) no se menciona.
                (if (s.repairAbandonDays > 0) " Recuerda que los equipos no retirados en ${s.repairAbandonDays} días se consideran abandonados." else ""),
        )
        if (RepairStatus.isPending(r.status)) list += Option(
            "Recibimos tu equipo",
            received(name, shop, dev, r.code, r.estimatedAt?.let { Time.date(it) }, link),
        )
        if (RepairStatus.isClosed(r.status)) list += Option(
            "Gracias",
            "Hola $name, gracias por confiar en $shop." + (r.warrantyUntil?.let { " Tu reparación (${r.code}) tiene garantía hasta el ${Time.date(it)}." } ?: ""),
        )
        return list
    }
}
