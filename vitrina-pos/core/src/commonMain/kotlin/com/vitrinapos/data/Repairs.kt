package com.vitrinapos.data

import com.vitrinapos.db.RepairEvent
import com.vitrinapos.db.RepairOrder
import kotlinx.datetime.daysUntil
import kotlinx.serialization.Serializable

/** Tipo de estado: decide en qué lista sale la orden y de qué color. */
enum class StatusKind(val title: String) {
    WORK("En proceso"), WAIT("En espera"), READY("Listo para entregar"), NOT_REPAIRED("No reparado"), DELIVERED("Entregado")
}

/** Un estado del taller. Los fijos ([locked]) se pueden renombrar, pero no quitar. */
data class StatusDef(val key: String, val label: String, val kind: StatusKind, val locked: Boolean = false)

/**
 * Estados de una reparación, en el orden en que suele avanzar.
 * La lista se puede editar en Configuración → Taller (se guarda en [AppSettings.repairStatuses]).
 */
object RepairStatus {
    const val RECEIVED = "RECIBIDO"
    const val DIAGNOSIS = "DIAGNOSTICO"
    const val APPROVAL = "APROBACION"
    const val PARTS = "REPUESTO"
    const val REPAIRING = "REPARACION"
    const val READY = "LISTO"
    const val DELIVERED = "ENTREGADO"
    const val NOT_REPAIRED = "NO_REPARADO"

    private val LOCKED = setOf(RECEIVED, READY, DELIVERED, NOT_REPAIRED)

    val defaults = listOf(
        StatusDef(RECEIVED, "Recibido", StatusKind.WORK, true),
        StatusDef(DIAGNOSIS, "En diagnóstico", StatusKind.WORK),
        StatusDef(APPROVAL, "Esperando aprobación", StatusKind.WAIT),
        StatusDef(PARTS, "Esperando repuesto", StatusKind.WAIT),
        StatusDef(REPAIRING, "En reparación", StatusKind.WORK),
        StatusDef(READY, "Listo para entregar", StatusKind.READY, true),
        StatusDef(DELIVERED, "Entregado", StatusKind.DELIVERED, true),
        StatusDef(NOT_REPAIRED, "No reparado", StatusKind.NOT_REPAIRED, true),
    )

    private val shortNames = mapOf(
        RECEIVED to "Recibido", DIAGNOSIS to "Diagnóstico", APPROVAL to "Aprobación", PARTS to "Repuesto",
        REPAIRING to "Reparando", READY to "Listo", DELIVERED to "Entregado", NOT_REPAIRED to "No reparado",
    )

    private var state = androidx.compose.runtime.mutableStateOf(defaults)
    val defs: List<StatusDef> get() = state.value

    /** Texto guardado: una línea por estado, "CLAVE|Nombre|TIPO". */
    fun encode(list: List<StatusDef>): String = list.joinToString("\n") { "${it.key}|${it.label.replace('|', '/').replace('\n', ' ')}|${it.kind.name}" }

    fun decode(text: String): List<StatusDef> {
        if (text.isBlank()) return defaults
        val parsed = text.lines().mapNotNull { line ->
            val p = line.split('|')
            if (p.size < 3 || p[0].isBlank()) return@mapNotNull null
            val kind = runCatching { StatusKind.valueOf(p[2]) }.getOrNull() ?: return@mapNotNull null
            StatusDef(p[0], p[1].ifBlank { p[0] }, kind, p[0] in LOCKED)
        }.distinctBy { it.key }
        // Los estados fijos siempre existen, aunque el texto esté dañado.
        val missing = defaults.filter { d -> d.locked && parsed.none { it.key == d.key } }
        return (parsed + missing).map { if (it.key in LOCKED) it.copy(kind = defaults.first { d -> d.key == it.key }.kind, locked = true) else it }
    }

    fun configure(text: String) {
        val list = decode(text)
        if (list != state.value) state.value = list
    }

    /** Clave nueva a partir del nombre (sin acentos ni espacios). */
    fun newKey(label: String, taken: Collection<String>): String {
        val base = java.text.Normalizer.normalize(label, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_').take(20).ifBlank { "ESTADO" }
        var k = base
        var i = 2
        while (k in taken) k = "${base}_${i++}"
        return k
    }

    fun def(s: String): StatusDef = defs.firstOrNull { it.key == s } ?: StatusDef(s, s.lowercase().replaceFirstChar { it.uppercase() }.replace('_', ' '), StatusKind.WORK)
    fun kind(s: String) = def(s).kind

    /** Orden en que se muestran: los de trabajo y espera, luego listo, no reparado y entregado. */
    val all: List<String> get() = defs.map { it.key }
    val flow: List<String> get() = defs.filter { it.kind != StatusKind.NOT_REPAIRED }.map { it.key }

    fun label(s: String) = def(s).label
    fun short(s: String): String {
        val d = def(s)
        val default = defaults.firstOrNull { it.key == s }
        return if (default != null && default.label == d.label) shortNames[s] ?: d.label else d.label
    }

    /** Todo lo que todavía no está listo cuenta como pendiente. */
    fun isPending(s: String) = kind(s) == StatusKind.WORK || kind(s) == StatusKind.WAIT
    fun isWaiting(s: String) = kind(s) == StatusKind.WAIT
    fun isReady(s: String) = kind(s) == StatusKind.READY || kind(s) == StatusKind.NOT_REPAIRED
    fun isClosed(s: String) = kind(s) == StatusKind.DELIVERED

    /** Siguiente paso sugerido: el próximo estado de trabajo (o "Listo"), saltando los de espera. */
    fun next(s: String): String? {
        if (!isPending(s)) return null
        val list = defs
        val i = list.indexOfFirst { it.key == s }
        return list.drop(i + 1).firstOrNull { it.kind == StatusKind.WORK || it.kind == StatusKind.READY }?.key ?: READY
    }
}

object DeviceTypes {
    const val PHONE = "TELEFONO"
    const val TABLET = "TABLET"
    const val LAPTOP = "LAPTOP"
    const val PC = "PC"
    const val OTHER = "OTRO"
    val all = listOf(PHONE, TABLET, LAPTOP, PC, OTHER)
    fun label(t: String) = when (t) { PHONE -> "Teléfono"; TABLET -> "Tablet"; LAPTOP -> "Laptop"; PC -> "PC"; else -> "Otro" }
    fun serialLabel(t: String) = if (t == PHONE || t == TABLET) "IMEI o serial" else "Número de serie"

    val brands = mapOf(
        PHONE to listOf("Samsung", "Apple", "Xiaomi", "Motorola", "Huawei", "Honor", "Oppo", "Tecno", "Infinix", "ZTE", "Realme"),
        TABLET to listOf("Samsung", "Apple", "Lenovo", "Huawei", "Xiaomi", "Amazon"),
        LAPTOP to listOf("HP", "Dell", "Lenovo", "Asus", "Acer", "Apple", "MSI", "Toshiba"),
        PC to listOf("HP", "Dell", "Lenovo", "Armada"),
        OTHER to emptyList(),
    )
}

/** Cómo llega el equipo: cada punto puede estar bien, mal o sin revisar. */
object Condition {
    val items = listOf("Enciende", "Pantalla", "Táctil", "Carga", "Cámara", "Audio", "Botones", "Señal / Wi-Fi", "Sin humedad")
    const val OK = "ok"
    const val BAD = "mal"
    const val UNKNOWN = "?"

    fun parse(text: String): Map<String, String> =
        text.split(';').mapNotNull { p -> p.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    fun format(m: Map<String, String>): String = m.filterValues { it != UNKNOWN }.entries.joinToString(";") { "${it.key}=${it.value}" }

    fun summary(text: String): String = parse(text).entries.joinToString(" · ") { (k, v) -> if (v == OK) "✓ $k" else "✕ $k" }

    /** Lo que llega con daño y lo que funciona (en el orden en que se marcó). */
    fun damaged(text: String): List<String> = parse(text).filterValues { it == BAD }.keys.toList()
    fun working(text: String): List<String> = parse(text).filterValues { it == OK }.keys.toList()

    // ---- "¿Llega con algún daño?" y "¿Qué funciona?" (Recibir equipo, paso 2) ----
    // Se guarda igual que antes (Pantalla=mal, Enciende=ok): las órdenes viejas se leen sin cambiar nada.

    /** Mojado: antes se marcaba "✗ Sin humedad"; las dos formas cuentan como mojado. */
    const val WET = "Mojado"
    const val LEGACY_DRY = "Sin humedad"

    /** Los daños de siempre (con "+ Otro" se agregan más). */
    val damageItems = listOf("Pantalla", "Tapa trasera", "Cámara", "Botones", WET)

    /** Lo que se prueba que funciona. */
    val workItems = listOf("Enciende", "Carga", "Táctil", "Cámara", "Audio", "Señal / Wi-Fi")

    private fun key(m: Map<String, String>, item: String) = m.keys.firstOrNull { it.equals(item, true) }

    /** El nombre con que se muestra un daño guardado: "Sin humedad" con daño es "Mojado". */
    fun damageLabel(item: String): String = if (item.equals(LEGACY_DRY, true)) WET else item

    /** Lo que llega con daño, como se muestra: "Pantalla", "Mojado"… (sin repetir, en el orden en que se marcó). */
    fun damageLabels(text: String): List<String> = damaged(text).map { damageLabel(it) }.distinctBy { it.lowercase() }

    /** "Llega con daño: Pantalla, Tapa trasera" (null si llega sin daños). */
    fun damageLine(text: String): String? = damageLabels(text).takeIf { it.isNotEmpty() }?.let { "Llega con daño: " + it.joinToString(", ") }

    /** "Funciona: Enciende, Carga" (null si no se marcó nada). */
    fun workingLine(text: String): String? = working(text).takeIf { it.isNotEmpty() }?.let { "Funciona: " + it.joinToString(", ") }

    fun isDamaged(text: String, item: String): Boolean {
        val m = parse(text)
        val bad = key(m, item)?.let { m[it] == BAD } ?: false
        return bad || (item.equals(WET, true) && key(m, LEGACY_DRY)?.let { m[it] == BAD } == true)
    }

    fun isWorking(text: String, item: String): Boolean = parse(text).let { m -> key(m, item)?.let { m[it] == OK } ?: false }

    /** Marca o desmarca un daño. Marcarlo quita el "funciona" del mismo punto (un punto es una cosa o la otra). */
    fun toggleDamage(text: String, item: String): String {
        val m = parse(text)
        val on = isDamaged(text, item)
        // Mojado reemplaza al "Sin humedad" de antes (marcado o no).
        val rest = m.filterKeys { !it.equals(item, true) && !(item.equals(WET, true) && it.equals(LEGACY_DRY, true)) }
        return format(if (on) rest else rest + (item to BAD))
    }

    /** Marca o desmarca que funciona. Marcarlo quita el daño del mismo punto. */
    fun toggleWorking(text: String, item: String): String {
        val m = parse(text)
        val rest = m.filterKeys { !it.equals(item, true) }
        return format(if (isWorking(text, item)) rest else rest + (item to OK))
    }

    /** Quita un punto (daño o funciona). */
    fun remove(text: String, item: String): String = format(parse(text).filterKeys { !it.equals(item, true) })
}

/** Teléfonos de RD: se guardan solo los números y se ven 809-555-1234. */
object Phones {
    const val LENGTH = 10

    fun digits(text: String): String = text.filter(Char::isDigit)

    /** Los números sin el código del país si se escribió con él (18095551234 → 8095551234). */
    fun local(text: String, country: String = "1"): String {
        val d = digits(text)
        val cc = digits(country)
        return if (cc.isNotEmpty() && d.length == LENGTH + cc.length && d.startsWith(cc)) d.drop(cc.length) else d
    }

    /** 809-555-1234 mientras se escribe (809, 809-5, 809-555-1…). Más de 10 números o con letras: como está. */
    fun format(text: String): String {
        if (text.isBlank() || text.any { !it.isDigit() } || text.length > LENGTH) return text
        return when {
            text.length <= 3 -> text
            text.length <= 6 -> text.take(3) + "-" + text.drop(3)
            else -> text.take(3) + "-" + text.substring(3, 6) + "-" + text.drop(6)
        }
    }

    /** Para mostrar uno guardado (de antes, con guiones o espacios, o solo números). */
    fun display(text: String, country: String = "1"): String {
        val l = local(text, country)
        return if (l.length == LENGTH) format(l) else text
    }

    fun valid(text: String, country: String = "1"): Boolean = local(text, country).length == LENGTH

    /** Lo que se dice debajo del teléfono. Vacío: la nota amarilla ([Hint.Tone.NOTE]). Nunca impide guardar. */
    fun hint(text: String, country: String = "1", withLink: Boolean = true): Hint {
        val n = local(text, country).length
        return when {
            n == 0 -> Hint(Hint.Tone.NOTE, "Sin teléfono no se le puede avisar por WhatsApp cuando esté listo. Puedes seguir sin él.")
            n < LENGTH -> (LENGTH - n).let { Hint(Hint.Tone.ERROR, if (it == 1) "Falta 1 número (son 10)" else "Faltan $it números (son 10)") }
            n > LENGTH -> (n - LENGTH).let { Hint(Hint.Tone.ERROR, if (it == 1) "Sobra 1 número (son 10)" else "Sobran $it números (son 10)") }
            withLink -> Hint(Hint.Tone.OK, "✓ Le llegará el WhatsApp y el enlace del estado")
            else -> Hint(Hint.Tone.OK, "✓ Le llegará el WhatsApp")
        }
    }
}

/** Un aviso debajo de un campo: verde (bien), amarillo (revisa), rojo (falta) o la nota amarilla en recuadro. */
data class Hint(val tone: Tone, val text: String) {
    enum class Tone { OK, WARN, ERROR, NOTE }
}

/** Nombres: cada palabra con mayúscula al inicio, menos "de", "la", "los"… en medio ("María de los Ángeles"). */
object Names {
    private val small = setOf("de", "del", "la", "las", "los", "y", "e")

    fun capitalize(text: String): String {
        val parts = text.split(' ')
        return parts.mapIndexed { i, w ->
            if (w.isEmpty()) return@mapIndexed w
            val done = i < parts.lastIndex // la palabra ya se terminó de escribir (le sigue un espacio)
            when {
                done && i > 0 && w.lowercase() in small -> w.lowercase()
                w[0].isLowerCase() -> w[0].uppercaseChar() + w.drop(1)
                else -> w
            }
        }.joinToString(" ")
    }
}

/** IMEI: 15 números con su dígito de control (Luhn). Con letras es un número de serie: no se revisa. */
object Imei {
    const val LENGTH = 15

    fun luhn(digits: String): Boolean {
        if (digits.isEmpty() || digits.any { !it.isDigit() }) return false
        var sum = 0
        digits.reversed().forEachIndexed { i, c ->
            var v = c - '0'
            if (i % 2 == 1) { v *= 2; if (v > 9) v -= 9 }
            sum += v
        }
        return sum % 10 == 0
    }

    /** Solo números (los espacios y guiones no cuentan): es un IMEI. */
    fun isNumeric(text: String): Boolean = text.isNotBlank() && text.none { it.isLetter() } && text.any { it.isDigit() }

    /** Cuántos números lleva (null si es un serial con letras o está vacío): para el "14 de 15". */
    fun count(text: String): Int? = if (isNumeric(text)) text.count(Char::isDigit) else null

    /** El aviso debajo del campo (null: vacío o serial con letras). Solo avisa, nunca impide guardar. */
    fun hint(text: String): Hint? {
        val n = count(text) ?: return null
        return when {
            n == LENGTH -> if (luhn(text.filter(Char::isDigit))) Hint(Hint.Tone.OK, "✓ IMEI válido") else Hint(Hint.Tone.WARN, "Este IMEI no parece válido, revísalo")
            n < LENGTH -> (LENGTH - n).let { Hint(Hint.Tone.WARN, if (it == 1) "Al IMEI le falta 1 número" else "Al IMEI le faltan $it números") }
            else -> (n - LENGTH).let { Hint(Hint.Tone.WARN, if (it == 1) "Al IMEI le sobra 1 número" else "Al IMEI le sobran $it números") }
        }
    }
}

object Accessories {
    val all = listOf("SIM", "Memoria", "Funda", "Cargador", "Cable", "Caja", "Lápiz", "Batería")

    fun parse(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    fun format(list: Collection<String>): String = list.joinToString(",")
}

/**
 * "+ Otro" en Recibir equipo: lo que el taller escribe a mano (un punto de cómo llega o un accesorio).
 * Se guarda igual que los de siempre (en conditionText y accessories), así que lo ven también las versiones de antes.
 * Los que se recuerdan van en la configuración del negocio, uno por línea.
 */
object RepairExtras {
    const val MAX_LEN = 30
    const val MAX_REMEMBERED = 30

    /** El nombre limpio: sin los signos con que se guarda la lista (; = , |) ni saltos de línea. Vacío = no sirve. */
    fun clean(text: String): String =
        text.replace(Regex("[;=,|\\n\\r\\t]+"), " ").replace(Regex("\\s+"), " ").trim().take(MAX_LEN).trim()

    fun parse(text: String): List<String> = text.lines().map { clean(it) }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    fun format(list: List<String>): String = list.map { clean(it) }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(MAX_REMEMBERED).joinToString("\n")

    /** Agrega a la lista recordada (si no estaba, sin fijarse en mayúsculas). */
    fun remember(stored: String, item: String): String {
        val list = parse(stored)
        val c = clean(item)
        if (c.isEmpty() || list.any { it.equals(c, true) }) return format(list)
        return format(list + c)
    }

    fun forget(stored: String, item: String): String = format(parse(stored).filterNot { it.equals(item, true) })

    /** Si ya está entre los de siempre o los recordados (sin fijarse en mayúsculas), el nombre que ya existe. */
    fun existing(item: String, vararg lists: List<String>): String? = lists.asSequence().flatten().firstOrNull { it.equals(clean(item), true) }
}

object UnlockTypes {
    const val NONE = "NONE"
    const val PIN = "PIN"
    const val PATTERN = "PATTERN"
    const val PASSWORD = "PASSWORD"
    fun label(t: String) = when (t) { PIN -> "PIN"; PATTERN -> "Patrón"; PASSWORD -> "Contraseña"; else -> "Ninguno" }
}

@Serializable
data class RepairDraft(
    val id: Long? = null,
    val clientId: Long? = null,
    val clientName: String = "",
    val clientPhone: String = "",
    val clientEmail: String = "",
    val deviceType: String = DeviceTypes.PHONE,
    val brand: String = "",
    val model: String = "",
    val serial: String = "",
    val color: String = "",
    val unlockType: String = UnlockTypes.NONE,
    val unlockCode: String = "",
    val problem: String = "",
    val conditionText: String = "",
    val accessories: String = "",
    val photos: String = "",
    val estimate: Long = 0,
    val deposit: Long = 0,
    val diagnosisFee: Long = 0,
    val estimatedAt: Long? = null,
    val technician: String = "",
    val notes: String = "",
    val warrantyDays: Int = 30,
    /** Reingreso (70): la orden de la que volvió el equipo (solo al recibirlo; editar la orden no lo cambia). */
    val prevId: Long? = null,
    /** Por qué volvió: '' / [RepairReturns.WARRANTY] / [RepairReturns.NEW] / [RepairReturns.CHECK]. */
    val returnKind: String = "",
)

fun repairCode(number: Long) = "REP-" + number.toString().padStart(4, '0')

/** Lo que falta por pagar de [price] después del abono (nunca negativo). */
fun repairBalance(price: Long, deposit: Long): Long = (price - deposit).coerceAtLeast(0)

/**
 * "Debe pagar al retirar": lo que el cliente paga cuando retira el equipo. Se calcula igual que al entregar: el precio
 * menos el abono. El precio es el total de la mano de obra y los repuestos si ya se cargaron ([linesTotal]); si no, el
 * presupuesto. Sin reparar, el diagnóstico. Entregado: lo que pagó.
 */
data class RepairDue(val kind: Kind, val amount: Long, val price: Long, val deposit: Long, val diagnosisFee: Long) {
    enum class Kind { OWES, PAID, NO_ESTIMATE, NOT_REPAIRED, DELIVERED }

    companion object {
        fun of(status: String, estimate: Long, deposit: Long, diagnosisFee: Long, total: Long, linesTotal: Long? = null): RepairDue {
            val k = RepairStatus.kind(status)
            if (k == StatusKind.DELIVERED) return RepairDue(Kind.DELIVERED, total, total, deposit, diagnosisFee)
            if (k == StatusKind.NOT_REPAIRED) {
                val owed = repairBalance(linesTotal ?: diagnosisFee, deposit)
                return RepairDue(if (owed > 0) Kind.NOT_REPAIRED else Kind.PAID, owed, linesTotal ?: diagnosisFee, deposit, diagnosisFee)
            }
            val price = linesTotal?.takeIf { it > 0 } ?: estimate
            if (price <= 0) return RepairDue(Kind.NO_ESTIMATE, 0, 0, deposit, diagnosisFee)
            val owed = repairBalance(price, deposit)
            return RepairDue(if (owed > 0) Kind.OWES else Kind.PAID, owed, price, deposit, diagnosisFee)
        }
    }
}

/** Lo que debe pagar al retirar esta orden (ver [RepairDue]). */
fun RepairOrder.due(linesTotal: Long? = null): RepairDue = RepairDue.of(status, estimate, deposit, diagnosisFee, total, linesTotal)

/**
 * Entrega estimada en palabras: "hoy", "mañana", "en 6 días" o, si pasó, "atrasado 2 días" ([late]).
 */
data class Eta(val text: String, val late: Boolean) {
    companion object {
        fun of(due: Long, now: Long = Time.now()): Eta {
            val days = Time.local(now).date.daysUntil(Time.local(due).date)
            return when {
                days == 0 -> Eta("hoy", false)
                days == 1 -> Eta("mañana", false)
                days > 1 -> Eta("en $days días", false)
                days == -1 -> Eta("atrasado 1 día", true)
                else -> Eta("atrasado ${-days} días", true)
            }
        }
    }
}

/** La orden como borrador para editarla (Recibir equipo o un cambio rápido, como agregar el teléfono). */
fun RepairOrder.toDraft(): RepairDraft = RepairDraft(
    id, clientId, clientName, clientPhone, clientEmail, deviceType, brand, model, serial, color, unlockType,
    unlockCode, problem, conditionText, accessories, photos, estimate, deposit, diagnosisFee, estimatedAt,
    technician, notes, warrantyDays.toInt(), prevId = prevId, returnKind = returnKind,
)

val RepairOrder.code: String get() = repairCode(number)
val RepairOrder.deviceName: String get() = listOf(brand, model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { DeviceTypes.label(deviceType) }
val RepairOrder.photoList: List<String> get() = photos.split(',').filter { it.isNotBlank() }

/** Lee el número de una orden desde el QR o el texto "REP-0042", o desde el enlace del QR del recibo (ver [RepairLink]). */
fun parseRepairCode(text: String): Long? = Regex("""(?i)^\s*REP-?(\d{1,8})\s*$""").find(text)?.groupValues?.get(1)?.toLongOrNull()
    ?: RepairLink.parse(text)?.number

/**
 * Enlace de cada orden para que el cliente vea cómo va su reparación sin escribir nada:
 * <dirección>/equipo/<negocio>.<firma del negocio>/<REP-0003>.<firma de la orden>.
 * Las firmas salen de la llave del taller ([AppSettings.repairKey], que crea la nube): con un enlace no se puede
 * armar el de otra orden ni el de otro negocio. Solo en la nube (un negocio sin nube no tiene página pública).
 */
object RepairLink {
    private fun hmac(key: String, text: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key.toByteArray(), "HmacSHA256"))
        return mac.doFinal(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** Una llave que sirve: la crea la nube con 32 letras y números. */
    fun usable(key: String) = key.length >= 16

    fun bizSig(key: String) = hmac(key, "equipo-negocio").take(10)
    fun orderSig(key: String, number: Long) = hmac(key, "equipo-orden:" + repairCode(number)).take(12)

    fun path(biz: Long, key: String, number: Long): String = "/equipo/$biz.${bizSig(key)}/${repairCode(number)}.${orderSig(key, number)}"
    fun url(base: String, biz: Long, key: String, number: Long): String = base.trimEnd('/') + path(biz, key, number)

    data class Parsed(val biz: Long, val bizSig: String, val number: Long, val orderSig: String)

    /**
     * Lee un enlace de orden (completo o solo la parte de /equipo/…). Acepta los signos cambiados por un lector
     * con el teclado en otro idioma (/ por -, : por Ñ…): solo se fija en las letras y números.
     */
    fun parse(text: String): Parsed? {
        val m = Regex("""(?i)equipo[^0-9a-z]+(\d{1,12})[^0-9a-z]([0-9a-f]{10})[^0-9a-z]+REP[^0-9a-z]?(\d{1,8})[^0-9a-z]([0-9a-f]{12})(?![0-9a-z])""").find(text) ?: return null
        val (biz, bs, n, os) = m.destructured
        return Parsed(biz.toLongOrNull() ?: return null, bs.lowercase(), n.toLongOrNull() ?: return null, os.lowercase())
    }

    /** El enlace es de verdad de ese negocio y de esa orden. */
    fun valid(key: String, p: Parsed): Boolean = usable(key) &&
        java.security.MessageDigest.isEqual(bizSig(key).toByteArray(), p.bizSig.toByteArray()) &&
        java.security.MessageDigest.isEqual(orderSig(key, p.number).toByteArray(), p.orderSig.toByteArray())

    /** Los 4 pasos que ve el cliente: Recibido → En proceso → Listo → Entregado (0 a 3), según el tipo del estado. */
    val steps = listOf("Recibido", "En proceso", "Listo", "Entregado")

    fun step(status: String, kind: StatusKind): Int = when (kind) {
        StatusKind.WORK, StatusKind.WAIT -> if (status == RepairStatus.RECEIVED) 0 else 1
        StatusKind.READY, StatusKind.NOT_REPAIRED -> 2
        StatusKind.DELIVERED -> 3
    }

    /** Nombre del 2.º paso: el estado de ahora ("En reparación", "Esperando repuesto"…) mientras se trabaja; si no, "". */
    fun stepLabel(step: Int, def: StatusDef?): String = if (step == 1) def?.label.orEmpty() else ""

    /** Cuándo pasó, como lo lee el cliente: "Hoy 1:03 p. m.", "Ayer 4:56 p. m." o "17 dic 10:15 a. m." (hora del negocio). */
    fun whenText(ms: Long): String = "${Time.relativeDay(ms)} ${Time.time(ms)}"

    /** Cuántos cambios de estado ve el cliente en "Lo que ha pasado". */
    const val HISTORY_MAX = 8

    /**
     * "Lo que ha pasado" para el cliente: solo los cambios de estado de la orden, del más nuevo al más viejo.
     * Se salta lo que no es un cambio de estado (el mismo estado otra vez: abonos, piezas, precios, avisos por WhatsApp)
     * y las notas; de cada evento solo sale el nombre del estado y la hora: nunca la nota, quién lo hizo ni montos.
     * Un estado que ya no existe en la lista del negocio no sale. Si el historial no llega al estado de ahora
     * (órdenes viejas), se agrega con la fecha de la orden.
     */
    fun history(events: List<RepairEvent>, defs: List<StatusDef>, current: String, currentAt: Long, max: Int = HISTORY_MAX): List<RepairHistoryItem> =
        changes(events, defs, current, currentAt, max).map { (st, at) -> RepairHistoryItem(st, whenText(at)) }

    /** Los cambios de estado que ve el cliente (nombre y hora), del más nuevo al más viejo. */
    private fun changes(events: List<RepairEvent>, defs: List<StatusDef>, current: String, currentAt: Long, max: Int): List<Pair<String, Long>> {
        val names = defs.associate { it.key to it.label }
        val seen = ArrayList<Pair<String, Long>>()
        for (e in events.sortedWith(compareBy({ it.createdAt }, { it.id }))) {
            if (RepairInfo.isSideEvent(e.status) || e.status !in names) continue
            if (e.note.trimStart().startsWith("Aviso por WhatsApp", ignoreCase = true)) continue
            if (seen.lastOrNull()?.first == e.status) continue
            seen += e.status to e.createdAt
        }
        if (current in names && seen.lastOrNull()?.first != current) seen += current to currentAt
        return seen.asReversed().take(max).map { (st, at) -> names.getValue(st) to at }
    }

    /** El título de una novedad en "Lo que ha pasado". */
    const val NEWS_TITLE = "💬 Mensaje del taller"

    /**
     * "Lo que ha pasado" con las novedades del taller ([RepairNews]) metidas por la hora entre los cambios de estado, de lo
     * más nuevo a lo más viejo. De cada novedad sale solo el texto y la hora (las últimas [newsMax]).
     */
    fun timeline(events: List<RepairEvent>, defs: List<StatusDef>, current: String, currentAt: Long, newsMax: Int = RepairNews.PUBLIC_MAX): List<RepairHistoryItem> {
        // A la misma hora: las novedades encima de los cambios de estado (se mandaron después) y la más nueva primero.
        val st = changes(events, defs, current, currentAt, HISTORY_MAX).mapIndexed { i, (name, at) -> Triple(at, -i, RepairHistoryItem(name, whenText(at))) }
        val news = RepairNews.of(events).takeLast(newsMax).mapIndexed { i, e -> Triple(e.createdAt, i + 1, RepairHistoryItem(NEWS_TITLE, whenText(e.createdAt), RepairNews.clean(e.note))) }
        return (st + news).sortedWith(compareByDescending<Triple<Long, Int, RepairHistoryItem>> { it.first }.thenByDescending { it.second }).map { it.third }
    }

    /**
     * La tarjeta "Mensaje del taller": la última novedad con el primer nombre de quien la mandó, su puesto ([role]) y la hora.
     * Null si la orden no tiene novedades.
     */
    fun latestNews(events: List<RepairEvent>, role: (String) -> String, now: Long = Time.now()): RepairNewsOut? {
        val e = RepairNews.last(events) ?: return null
        return RepairNewsOut(
            RepairNews.clean(e.note), whenText(e.createdAt), RepairNews.senderName(e.userName), role(e.userName),
            fresh = now - e.createdAt in 0 until RepairNews.FRESH_HOURS * 3_600_000L,
        )
    }
}

/**
 * Un renglón de "Lo que ha pasado": el nombre del estado y cuándo. Una novedad del taller lleva además su [text]
 * (y de título [RepairLink.NEWS_TITLE]).
 */
@Serializable
data class RepairHistoryItem(val status: String, val at: String, val text: String = "")

/**
 * Lo que ve el cliente en la página de su orden: el negocio, el equipo, el código, el estado y las fechas.
 * Nunca su nombre, su teléfono, los precios ni las notas.
 */
@Serializable
data class RepairPublicOut(
    val business: String,
    val device: String,
    val code: String,
    val status: String,
    val step: Int,
    val kind: String,
    val estimated: String = "",
    val updated: String = "",
    /** Nombre del 2.º paso cuando va por ahí (el estado de ahora); vacío = "En proceso". */
    val stepLabel: String = "",
    /** Los cambios de estado, del más nuevo al más viejo (sin notas ni quién). */
    val history: List<RepairHistoryItem> = emptyList(),
    /** El tipo de equipo ("Celular", "Laptop"…) debajo de la marca y el modelo; vacío si [device] ya es el tipo. */
    val deviceType: String = "",
    /** El teléfono del negocio para "Llamar" (solo números) y para WhatsApp (con el código del país); vacíos = sin botón. */
    val phone: String = "",
    val whatsapp: String = "",
    /** "Cómo llegar": el enlace de Google Maps del negocio o su dirección en Google Maps; vacío = sin botón. */
    val mapUrl: String = "",
    /** El logo del negocio (dirección de la foto, solo para esta orden); vacío = el dibujito de la llave. */
    val logo: String = "",
    /** La primera foto del equipo que se tomó en el taller; vacía = el dibujito de su tipo ([deviceKind]). */
    val photo: String = "",
    /** El tipo guardado (TELEFONO, TABLET, LAPTOP, PC, OTRO): el dibujito cuando no hay foto. */
    val deviceKind: String = "",
    /** La última novedad del taller ("Mensaje del taller"); null = la orden no tiene (la página se ve como siempre). */
    val news: RepairNewsOut? = null,
    /**
     * Huella de todo lo de arriba: la página la manda de vuelta y el servidor espera (hasta 25 s) a que cambie
     * para contestar, así el cliente ve el cambio de estado al momento sin preguntar cada rato.
     */
    val version: String = "",
)

/** Días que lleva listo esperando que lo retiren (0 si no está listo). */
fun RepairOrder.daysWaiting(now: Long = Time.now()): Int =
    if (!RepairStatus.isReady(status)) 0 else ((Time.startOfDay(now) - Time.startOfDay(updatedAt)) / 86_400_000L).toInt()

fun RepairOrder.isAbandoned(abandonDays: Int, now: Long = Time.now()): Boolean = abandonDays > 0 && daysWaiting(now) >= abandonDays

/** Fin de la garantía de un equipo entregado reparado (null si no tiene). */
val RepairOrder.warrantyUntil: Long? get() =
    deliveredAt?.takeIf { RepairStatus.isClosed(status) && warrantyDays > 0 }?.let { Time.addDays(Time.startOfDay(it), warrantyDays.toInt()) + 86_399_999L }

/** Teléfono para WhatsApp: solo números, con el código del país si falta. */
fun whatsappNumber(phone: String, countryCode: String): String? {
    val d = phone.filter(Char::isDigit)
    if (d.length < 7) return null
    val cc = countryCode.filter(Char::isDigit)
    return if (d.length <= 10 && cc.isNotEmpty()) cc + d.trimStart('0') else d
}

/** Días desde la entrega estimada (positivo = atrasado). */
fun RepairOrder.daysLate(now: Long = Time.now()): Int {
    val due = estimatedAt ?: return 0
    if (!RepairStatus.isPending(status)) return 0
    return ((Time.startOfDay(now) - Time.startOfDay(due)) / 86_400_000L).toInt()
}
