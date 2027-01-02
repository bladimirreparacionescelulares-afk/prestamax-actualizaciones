package com.vitrinapos.data

/**
 * Cómo está conectada la impresora de este equipo (tickets o etiquetas). Lo dice el comienzo de su id:
 * - "net:IP:puerto": de red, por cable o Wi-Fi (se le mandan los bytes al puerto 9100).
 * - "usb:VVVV:PPPP": USB directo (en la Mac y en Android), por el número del fabricante y del modelo.
 * - Sin prefijo (las ya guardadas): en la computadora, una impresora instalada en Windows o en la Mac;
 *   en Android, la dirección Bluetooth.
 */
object PrinterLink {
    /** USB o "de la computadora" (en la computadora también las instaladas en el sistema). */
    const val USB = "usb"
    /** Red: cable de red o Wi-Fi. */
    const val NET = "net"
    /** Bluetooth (solo en Android). */
    const val BT = "bt"

    const val NET_PREFIX = "net:"
    const val USB_PREFIX = "usb:"
    const val NET_PORT = 9100

    /** Formas de conectar que se ofrecen en cada equipo, en el orden en que salen. */
    fun choices(isDesktop: Boolean): List<String> = if (isDesktop) listOf(USB, NET) else listOf(BT, USB, NET)

    /** La forma de conexión de una impresora ya elegida (las guardadas antes no tienen prefijo). */
    fun of(printerId: String, isDesktop: Boolean): String = when {
        printerId.startsWith(NET_PREFIX) -> NET
        printerId.startsWith(USB_PREFIX) -> USB
        isDesktop -> USB
        else -> BT
    }

    /**
     * La forma que se muestra en Configuración: la guardada si este equipo la tiene; si no (una configuración de antes,
     * sin "printerLink"), la que dice la impresora elegida; sin impresora, la primera de este equipo.
     */
    fun resolve(stored: String, printerId: String, isDesktop: Boolean): String = when {
        stored in choices(isDesktop) -> stored
        printerId.isNotBlank() -> of(printerId, isDesktop)
        else -> choices(isDesktop).first()
    }

    /** Hace falta el permiso de Bluetooth para imprimir en esa impresora (solo en Android, y solo si es Bluetooth). */
    fun needsBluetooth(printerId: String, isDesktop: Boolean): Boolean =
        !isDesktop && printerId.isNotBlank() && of(printerId, false) == BT

    fun netId(host: String, port: Int = NET_PORT) = "$NET_PREFIX$host:$port"

    /** IP y puerto de una impresora de red ("net:192.168.1.50:9100"). Null si no es de red. */
    fun parseNet(id: String): Pair<String, Int>? {
        if (!id.startsWith(NET_PREFIX)) return null
        val rest = id.removePrefix(NET_PREFIX)
        if (':' !in rest) return rest to NET_PORT
        val host = rest.substringBeforeLast(':')
        val port = rest.substringAfterLast(':').toIntOrNull() ?: NET_PORT
        return host to port
    }

    /**
     * Lo que la persona escribió como dirección de la impresora: "192.168.1.50", "192.168.1.50:9100" o un nombre de la
     * red ("impresora-caja"). Se aceptan comas en vez de puntos (el teclado numérico del celular). Null si no sirve.
     */
    fun parseAddress(text: String, portText: String = ""): Pair<String, Int>? {
        var host = text.trim().replace(',', '.').removePrefix("http://").removePrefix("https://").trimEnd('/')
        var port = portText.trim().toIntOrNull()
        if (host.count { it == ':' } == 1) {
            port = port ?: host.substringAfter(':').toIntOrNull() ?: return null
            host = host.substringBefore(':')
        }
        if (host.isEmpty() || host.any { it.isWhitespace() }) return null
        val p = port ?: NET_PORT
        if (p !in 1..65535) return null
        val parts = host.split('.')
        val numeric = parts.all { s -> s.isNotEmpty() && s.all(Char::isDigit) }
        if (numeric) {
            if (parts.size != 4 || parts.any { (it.toIntOrNull() ?: 999) > 255 }) return null
        } else if (!host.all { it.isLetterOrDigit() || it == '-' || it == '.' }) return null
        return host to p
    }

    /** "192.168.1.x": la red de una IP, como se le dice a la persona. */
    fun network(ip: String): String = ip.substringBeforeLast('.', ip) + ".x"

    fun usbId(vendorId: Int, productId: Int) = USB_PREFIX + "%04x:%04x".format(vendorId, productId)

    /** Fabricante y modelo de una impresora USB directa ("usb:0416:5011"). Null si no es USB directa. */
    fun parseUsb(id: String): Pair<Int, Int>? {
        if (!id.startsWith(USB_PREFIX)) return null
        val p = id.removePrefix(USB_PREFIX).split(':')
        if (p.size < 2) return null
        val v = p[0].toIntOrNull(16) ?: return null
        val d = p[1].toIntOrNull(16) ?: return null
        return v to d
    }

    /**
     * Fabricantes de impresoras de tickets y etiquetas que a veces no se anuncian como "impresora" por USB (clase 7) sino
     * con una conexión propia. Con estos se acepta cualquier interfaz que reciba datos. Los adaptadores USB-serie
     * (CH340, Prolific, FTDI) no van aquí: esos son de básculas.
     */
    val THERMAL_VENDORS = setOf(
        0x04B8, // Epson
        0x0519, // Star Micronics
        0x1504, // Bixolon
        0x1D90, // Citizen
        0x154F, // SNBC
        0x0DD4, // Custom
        0x0416, // Winbond (muchas POS-58 / POS-80 genéricas)
        0x0FE6, // impresoras genéricas de 58 mm
        0x28E9, // GD32 (Xprinter nuevas)
        0x20D1, // Rongta
        0x2D37, // Zjiang
        0x0A5F, // Zebra
        0x1203, // TSC
    )

    /** Clase USB de las impresoras. */
    const val USB_CLASS_PRINTER = 7
    /** Clase "del fabricante" (conexión propia). */
    const val USB_CLASS_VENDOR = 0xFF

    /**
     * Si una interfaz USB sirve para mandarle tickets: es de impresora (clase 7), o es de un fabricante de impresoras
     * y tiene por dónde recibir datos.
     */
    fun isPrinterInterface(vendorId: Int, interfaceClass: Int, hasBulkOut: Boolean): Boolean =
        hasBulkOut && (interfaceClass == USB_CLASS_PRINTER || (vendorId in THERMAL_VENDORS && interfaceClass == USB_CLASS_VENDOR))
}
