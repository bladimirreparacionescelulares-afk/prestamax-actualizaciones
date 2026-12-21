package com.vitrinapos.data

/**
 * Encontrar otra vez la impresora de la computadora (Mac o Linux) cuando la guardada no responde por donde se guardó:
 * - Una impresora "USB directo" ("usb:0416:5011") que la Mac tomó al encenderse (la agregó en Ajustes del Sistema): se
 *   imprime por la cola del sistema que es esa misma impresora (su dirección usb://Marca/Modelo en `lpstat -v`).
 * - Una impresora de la computadora que el sistema volvió a agregar con otro nombre (POS_80 → POS_80_2): la cola con la
 *   misma dirección, o con el mismo nombre y un número.
 * Todo con lo que dice `lpstat -v` ("cola → dirección"); aquí no se corre nada.
 */
object PrinterQueues {
    /** "device for POS_80: usb://Printer/POS-80?serial=…" → POS_80 → usb://Printer/POS-80?serial=…. */
    fun parseLpstat(text: String): Map<String, String> = text.lines().mapNotNull { line ->
        val m = Regex("""^device for ([^:\s]+):\s+(\S+)""").find(line.trim()) ?: return@mapNotNull null
        m.groupValues[1] to m.groupValues[2]
    }.toMap()

    /** Marca, modelo y número de serie de una dirección usb:// de CUPS (sin los %20). */
    data class UsbUri(val make: String, val model: String, val serial: String)

    fun usbUri(uri: String): UsbUri? {
        if (!uri.startsWith("usb://", ignoreCase = true)) return null
        val rest = uri.substring(6)
        val path = rest.substringBefore('?')
        val query = rest.substringAfter('?', "")
        val parts = path.split('/').map(::decode)
        val serial = query.split('&').firstOrNull { it.startsWith("serial=", true) }?.substringAfter('=')?.let(::decode).orEmpty()
        return UsbUri(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "" }, serial)
    }

    private fun decode(s: String): String = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    /** Palabras que no dicen qué impresora es. */
    private val common = setOf("usb", "directo", "impresora", "printer", "de", "la", "computadora", "por", "pos", "thermal", "receipt")

    /** Palabras (y números) de un nombre, para comparar el de la impresora con la dirección de una cola. */
    fun words(text: String): Set<String> = text.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }.toSet()

    /**
     * La cola de la computadora que es la impresora USB directa [printerName] ("Q-Max QCCP-80H · USB directo"):
     * - la que sirvió la última vez ([remembered]), si sigue ahí;
     * - si no, la cola por USB cuya marca y modelo se parecen más al nombre;
     * - si no se parece ninguna pero hay una sola cola por USB, esa.
     * Null si no hay ninguna por USB (o hay varias y ninguna se parece).
     */
    fun queueForUsb(printerName: String, uris: Map<String, String>, remembered: String? = null): String? {
        val usb = uris.filterValues { usbUri(it) != null }
        if (remembered != null && remembered in usb) return remembered
        if (usb.isEmpty()) return null
        val name = words(printerName)
        val strong = name - common
        fun score(uri: String): Int {
            val u = usbUri(uri) ?: return 0
            val w = words(u.make + " " + u.model)
            return (w intersect strong).size * 10 + (w intersect name).size
        }
        val best = usb.entries.map { it.key to score(it.value) }.filter { it.second > 0 }.sortedWith(compareBy({ -it.second }, { it.first }))
        if (best.isNotEmpty()) return best.first().first
        return usb.keys.singleOrNull()
    }

    /** [other] es [name] con el número que le pone el sistema al agregarla otra vez: POS_80 → POS_80_2, "POS-80 (copia 1)". */
    private fun numbered(name: String, other: String): Boolean {
        val n = Regex.escape(name.lowercase())
        return Regex("^$n(_\\d+| \\((copia|copy)( \\d+)?\\))$").matches(other.lowercase())
    }

    /**
     * La cola guardada [saved] si sigue ahí; si no (el sistema la volvió a agregar con otro nombre), la que tiene la
     * dirección de antes ([rememberedUri]: la misma, o la misma marca, modelo y serie), y si no la que se llama igual con
     * un número (POS_80 → POS_80_2). Null si no se encuentra.
     */
    fun queueFor(saved: String, uris: Map<String, String>, rememberedUri: String? = null): String? {
        if (saved in uris) return saved
        if (!rememberedUri.isNullOrBlank()) {
            uris.entries.filter { it.value == rememberedUri }.minByOrNull { it.key }?.let { return it.key }
            val was = usbUri(rememberedUri)
            if (was != null) uris.entries.filter { usbUri(it.value)?.let { u -> u.make.equals(was.make, true) && u.model.equals(was.model, true) && u.serial == was.serial } == true }
                .minByOrNull { it.key }?.let { return it.key }
        }
        return uris.keys.filter { numbered(saved, it) || numbered(it, saved) }.minOrNull()
    }

    /**
     * "cola → descripción" de `lpstat -l -p`: en la Mac, Java da el nombre que se ve ("POS-80", la descripción) y no
     * el de la cola ("POS_80"), y `lp -d` solo entiende el de la cola.
     *   printer POS_80 is idle.  enabled since …
     *   \tDescription: POS-80
     */
    fun parseDescriptions(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var queue: String? = null
        for (raw in text.lines()) {
            val head = Regex("""^printer (\S+)\s""").find("$raw ")
            if (head != null) { queue = head.groupValues[1]; out.getOrPut(head.groupValues[1]) { "" }; continue }
            val line = raw.trim()
            if (queue != null && line.startsWith("Description:", ignoreCase = true)) out[queue!!] = line.substringAfter(':').trim()
        }
        return out
    }

    private fun squash(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), "")

    /**
     * La cola de CUPS para la impresora que Java llama [name]: la que se llama así; si no, la que tiene esa descripción;
     * si no, la que se escribe igual sin espacios ni signos ("POS-80" ↔ "POS_80"). Null si no hay ninguna.
     */
    fun lpQueue(name: String, descriptions: Map<String, String>, otherQueues: Set<String> = emptySet()): String? {
        val queues = descriptions.keys + otherQueues
        if (name in queues) return name
        descriptions.entries.firstOrNull { it.value == name }?.let { return it.key }
        descriptions.entries.firstOrNull { it.value.equals(name, ignoreCase = true) }?.let { return it.key }
        val n = squash(name)
        if (n.isEmpty()) return null
        queues.firstOrNull { squash(it) == n }?.let { return it }
        return descriptions.entries.firstOrNull { squash(it.value) == n }?.key
    }
}
