package com.vitrinapos.print

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.deviceName
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.text.Normalizer

/**
 * Un ticket como lista de líneas con formato. Sirve para imprimir (ESC/POS)
 * y para mostrar la vista previa en pantalla con el mismo contenido.
 * [ascii]: "Imprimir sin acentos" está encendido; el recuadro del total se dibuja con +---+ (sin los signos de recuadro).
 */
class Ticket(val width: Int, val design: Design = Design.CLASSIC, val ascii: Boolean = false) {
    /** [Tall]: letra de doble alto y ancho normal (cabe lo mismo por línea, se lee mejor). */
    enum class Style { Normal, Bold, Big, Tall }
    enum class Align { Left, Center, Right }

    /**
     * Diseños del ticket (Configuración → Impresora y ticket → Cambiar diseño). Cambian cómo se ve, no lo que dice: todos
     * llevan lo mismo (e-CF, NCF, cliente, crédito, saldo a favor, ofertas, taller…). [minor] y [major]: la raya de cada
     * diseño entre partes del ticket (null = una línea en blanco). El nombre ([name]) es lo que se guarda.
     */
    enum class Design(val number: Int, val title: String, val detail: String, val minor: Char?, val major: Char?) {
        MODERN(1, "Moderno", "Franjas negras y el total grande al centro", '-', '='),
        CLASSIC(2, "Ordenado", "Columnas alineadas y el total en una franja negra", '-', '='),
        DASHED(3, "Clásico", "Guiones y el total en una sola línea", '-', '-'),
        COMPACT(4, "Compacto", "Ahorra papel: una línea por producto", '-', '-'),
        BOXED(5, "Total en recuadro", "El total dentro de un cuadro, sin letra gigante", '-', '='),
        ELEGANT(6, "Elegante", "Centrado, con doble línea y pocas rayas", null, '='),
        LARGE(7, "Letra grande", "Fácil de leer: productos y total más grandes", '-', '='),
        MINIMAL(8, "Minimal", "Sin franjas ni rayas, solo espacios", null, null),
        SAVINGS(9, "Con ahorro y ITBIS", "Lo que ahorró el cliente y el detalle del ITBIS", '-', '='),
        SOCIAL(10, "Con redes y QR", "Tu mensaje al final y un QR a tu WhatsApp o redes", '-', '='),
        // Del 11 en adelante: sin franjas negras ni bloques negros de lado a lado (las impresoras baratas que se quedan sin
        // corriente con la franja del total se reinician a mitad del ticket). Solo letras, rayas, puntos y cuadros de signos.
        DETAILED(11, "Detallado", "El ITBIS de cada producto · gasta poca energía", '-', '='),
        INVOICE(12, "Factura", "Cuadro y columna de precio · gasta poca energía", '-', '-'),
        DOTTED(13, "Punteado", "Puntitos hasta el precio · gasta poca energía", '.', '.'),
        MARKET(14, "Supermercado", "Estilo súper: 2 @ precio · gasta poca energía", '-', '*'),
        LIGHT(15, "Ultraligero", "Sin letra grande · gasta muy poca energía", null, '.');

        /** Los diseños nuevos (11 al 15): ninguna línea en blanco sobre negro, para impresoras que se quedan sin corriente. */
        val lowEnergy: Boolean get() = number >= 11

        companion object {
            /** El diseño guardado. Los nombres viejos que se hayan guardado ("Ordenado", "Moderno") también sirven. */
            fun of(key: String) = entries.firstOrNull { it.name == key }
                ?: entries.firstOrNull { it.title.equals(key.trim(), ignoreCase = true) } ?: CLASSIC
        }
    }

    /**
     * Una línea del ticket. [inverse]: letras blancas sobre fondo negro (franja). [logo]: aquí va el logo del negocio.
     * [qr] y [barcode]: códigos que dibuja la propia impresora. [tight]: sin espacio entre esta línea y la de abajo (el
     * recuadro del total: las rayitas verticales se unen).
     */
    data class Line(
        val text: String, val style: Style = Style.Normal, val align: Align = Align.Left, val qr: String? = null,
        val inverse: Boolean = false, val barcode: String? = null, val logo: Boolean = false, val tight: Boolean = false,
    )

    val lines = mutableListOf<Line>()

    /**
     * Cambiar por otro producto (84): un vale de cambio con que se pagó la venta. [label]: "Cambio venta #128" (o
     * "Vale VC-7K3P"); [footer]: "Cambio de: Forro A54 (venta #128)"; [note]: lo que pasó con lo que sobró.
     */
    data class ChangeLine(val label: String, val amount: Long, val footer: String = "", val note: String = "")

    /** Caracteres por línea con ese estilo (la letra grande ocupa el doble). */
    fun cols(style: Style) = if (style == Style.Big) width / 2 else width

    fun center(text: String, style: Style = Style.Normal) {
        wrap(text, cols(style)).forEach { lines += Line(it.trim(), style, Align.Center) }
    }

    /**
     * Texto a la izquierda. Lo que no cabe pasa a la línea siguiente por palabras, con [hang] espacios de sangría
     * ("Funciona: Enciende, Táctil," y debajo "  Cámara, Audio"): nunca se corta.
     */
    fun left(text: String, style: Style = Style.Normal, hang: Int = 2) {
        wrap(text, cols(style), hang).forEach { lines += Line(it, style, Align.Left) }
    }

    /** Texto con sangría: las líneas que no caben siguen con la misma sangría. */
    fun indented(indent: Int, text: String, style: Style = Style.Normal) {
        wrap(" ".repeat(indent) + text.trimStart(), cols(style)).forEach { lines += Line(it, style) }
    }

    /** Línea ya formateada (columnas): se respeta tal cual. Si por algo no cabe, pasa a la siguiente sin perder nada. */
    fun raw(text: String, style: Style = Style.Normal) {
        val t = text.trimEnd()
        if (t.length <= cols(style)) lines += Line(t, style) else wrap(t, cols(style)).forEach { lines += Line(it, style) }
    }

    /** Código QR impreso por la propia impresora (comando ESC/POS). */
    fun qr(data: String) { lines += Line("[ QR $data ]", Style.Normal, Align.Center, qr = data) }

    /** Código de barras (Code 128) impreso por la impresora, con el texto debajo. */
    fun barcode(data: String) {
        lines += Line("[ $data ]", Style.Normal, Align.Center, barcode = data)
        center(data)
    }

    /** Lugar del logo: se imprime solo si el negocio tiene logo y está encendido en Configuración. */
    fun logo() { lines += Line("[ LOGO ]", Style.Normal, Align.Center, logo = true) }

    fun separator(c: Char = '-') { lines += Line(c.toString().repeat(width)) }

    fun blank() { lines += Line("") }

    /** Una línea en blanco, si la de arriba no lo es ya (los diseños sin rayas no amontonan espacios). */
    fun gap() { if (lines.lastOrNull()?.let { it.text.isEmpty() && !it.logo && it.qr == null && it.barcode == null } != true) blank() }

    /** La raya entre partes del ticket, la de este diseño ("-", o un espacio en los diseños sin rayas). */
    fun rule() { design.minor?.let { separator(it) } ?: gap() }

    /** La raya fuerte (arriba y abajo de la venta): "=" en Ordenado, "-" en Clásico, un espacio en Minimal. */
    fun majorRule() { design.major?.let { separator(it) } ?: gap() }

    /** Franja negra de lado a lado con el texto en blanco. Un título largo sigue en otra franja debajo. */
    fun band(text: String, align: Align = Align.Center, style: Style = Style.Bold) {
        val w = cols(style)
        if (align == Align.Left) wrap(text, w - 1).forEach { lines += Line(" $it", style, align, inverse = true) }
        else wrap(text, w).forEach { lines += Line(it.trim(), style, align, inverse = true) }
    }

    /** Título de una sección: en negrita centrado (Ordenado y los demás) o en una franja negra (Moderno). */
    fun title(text: String) = if (design == Design.MODERN) band(text) else center(text, Style.Bold)

    /**
     * Texto a la izquierda y a la derecha en la misma línea. Si no caben juntos: un importe corto se queda a la derecha
     * de la última línea del texto (el texto pasa a la siguiente por palabras); un valor largo va solo en la línea de
     * abajo, a la derecha. Nada se corta.
     */
    fun pair(left: String, right: String, style: Style = Style.Normal, inverse: Boolean = false) {
        // Si no cabe en letra grande, se imprime en negrita de tamaño normal.
        if (style == Style.Big && left.length + right.length + 1 > width / 2) return pair(left, right, Style.Bold, inverse)
        val w = cols(style)
        val l = left.trimEnd()
        // Punteado: puntitos entre el nombre y el importe ("Cargador tipo C ....... 550.00"), con un espacio a cada lado.
        fun fill(a: String, b: String): String {
            val gap = (w - a.length - b.length).coerceAtLeast(1)
            return if (design == Design.DOTTED && !inverse && gap >= 4 && a.isNotBlank() && b.isNotBlank()) " " + ".".repeat(gap - 2) + " " else " ".repeat(gap)
        }
        fun line(a: String, b: String) = Line(a + fill(a, b) + b, style, inverse = inverse)
        val room = w - right.length - 1
        when {
            l.length + 1 + right.length <= w -> lines += line(l, right)
            right.isEmpty() -> wrap(l, w, 2).forEach { lines += Line(it, style, inverse = inverse) }
            // Un texto largo (el nombre de un artículo) pasa a la línea siguiente y el importe queda en la última.
            l.length > w && right.length <= w / 2 && l.split(' ').all { it.length <= room - 4 } -> {
                val parts = wrap(l, room, 2)
                parts.dropLast(1).forEach { lines += Line(it, style, inverse = inverse) }
                lines += line(parts.last(), right)
            }
            // Si no, el texto en su línea y el valor solo en la de abajo, a la derecha.
            else -> {
                if (l.isNotBlank()) wrap(l, w, 2).forEach { lines += Line(it, style, inverse = inverse) }
                wrap(right, w).forEach { lines += Line(it.trim(), style, Align.Right, inverse = inverse) }
            }
        }
    }

    /**
     * Etiqueta a la izquierda y valor a la derecha. Si el valor es largo (un cliente con nombre largo),
     * la etiqueta va sola y el valor debajo, a la derecha, sin cortarse.
     */
    fun kv(label: String, value: String, style: Style = Style.Normal) {
        if (label.length + value.length + 1 <= cols(style)) return pair(label, value, style)
        left(label, style)
        wrap(value, cols(style) - 2).forEach { lines += Line(it.trim(), style, Align.Right) }
    }

    /**
     * Un cuadro de signos (┌─┐ │ └─┘, o +-+ y | sin acentos) con una fila por par: el texto a la izquierda y el valor a la
     * derecha. Lo que no cabe pasa a otra fila del cuadro; nada se corta. Las líneas van pegadas para que el cuadro salga
     * cerrado. Es raya fina, no negro sólido: no gasta energía como una franja.
     */
    fun box(rows: List<Pair<String, String>>, style: Style = Style.Normal) {
        val chars = if (ascii) "++++-|" else "┌┐└┘─│"
        val w = cols(style)
        val inner = w - 4
        val h = chars[4].toString(); val v = chars[5].toString()
        lines += Line("${chars[0]}" + h.repeat(w - 2) + chars[1], style, tight = true)
        fun row(a: String, b: String) { lines += Line("$v " + a + " ".repeat((inner - a.length - b.length).coerceAtLeast(0)) + b + " $v", style, tight = true) }
        for ((a, b) in rows) {
            if (a.length + (if (b.isEmpty()) 0 else b.length + 1) <= inner) { row(a, b); continue }
            if (a.isNotEmpty()) wrap(a, inner, 2).forEach { row(it, "") }
            if (b.isNotEmpty()) wrap(b, inner).forEach { row("", it.trim()) }
        }
        lines += Line("${chars[2]}" + h.repeat(w - 2) + chars[3], style, tight = true)
    }

    /** Puntos de ancho del papel (12 por letra): 58 mm = 384, 80 mm = 576. */
    val paperDots: Int get() = width * 12

    /** Módulos por lado del QR (sin margen), como lo arma la impresora (modelo 2, corrección M). */
    fun qrModules(data: String): Int = runCatching { com.vitrinapos.ui.components.QrCodes.matrix(data).width }.getOrDefault(29)

    /** Puntos por módulo del QR: el de siempre (6 en 58 mm, 7 en 80 mm), más pequeño si un enlace largo no cabe en el papel. */
    fun qrModuleDots(data: String): Int = minOf(if (width >= 48) 7 else 6, (paperDots * 0.9 / (qrModules(data) + 4)).toInt()).coerceAtLeast(2)

    /** Puntos por barra del código de barras: 3 en 80 mm y 2 en 58 mm, menos si un código largo no cabe. */
    fun barcodeModuleDots(data: String): Int {
        val modules = runCatching { com.vitrinapos.ui.components.code128Modules(data).size }.getOrDefault(100)
        return minOf(if (width >= 48) 3 else 2, paperDots * 95 / 100 / modules.coerceAtLeast(1)).coerceAtLeast(1)
    }

    /** Vista previa como texto plano. */
    fun preview(): String = lines.joinToString("\n") { aligned(it) }

    /** Texto de la línea ya alineado dentro de su ancho (la mitad en letra grande). Las franjas llegan de lado a lado. */
    fun aligned(line: Line): String {
        val w = cols(line.style)
        val t = when (line.align) {
            Align.Left -> line.text
            Align.Center -> " ".repeat(((w - line.text.length) / 2).coerceAtLeast(0)) + line.text
            Align.Right -> line.text.padStart(w)
        }
        return if (line.inverse) t.padEnd(w) else t
    }

    /**
     * Las líneas de una franja negra seguidas (un título largo en dos franjas, el total de 58 mm) son una sola franja: a
     * cada una se le pone negro de más arriba (si es la primera) y abajo (si es la última), para que la franja quede más
     * alta que la letra y la parte de arriba de la T no se corte en la impresora.
     */
    fun bandEdges(i: Int): Pair<Boolean, Boolean> {
        val l = lines[i]
        if (!l.inverse) return false to false
        return (lines.getOrNull(i - 1)?.inverse != true) to (lines.getOrNull(i + 1)?.inverse != true)
    }

    /** Bytes ESC/POS para impresoras térmicas compatibles con Epson. [logo]: el logo ya en puntos (o null para no imprimirlo). */
    fun escPos(ascii: Boolean, openDrawer: Boolean, cut: Boolean = true, logo: MonoBitmap? = null): ByteArray {
        val out = ByteArrayOutputStream()
        val cp850 = if (ascii) null else runCatching { Charset.forName("IBM850") }.getOrNull()
        fun cmd(vararg b: Int) = b.forEach { out.write(it) }
        cmd(0x1B, 0x40) // inicializar
        if (cp850 != null) cmd(0x1B, 0x74, 2) // tabla de caracteres PC850 (acentos y ñ)
        for ((i, line) in lines.withIndex()) {
            if (line.logo) {
                if (logo != null) { out.write(LogoRaster.escPos(logo)); cmd(0x1B, 0x64, 1) }
                continue
            }
            cmd(0x1B, 0x61, when (line.align) { Align.Left -> 0; Align.Center -> 1; Align.Right -> 2 })
            if (line.qr != null) {
                val data = line.qr.toByteArray(Charsets.US_ASCII)
                cmd(0x1D, 0x28, 0x6B, 4, 0, 49, 65, 50, 0) // modelo 2
                cmd(0x1D, 0x28, 0x6B, 3, 0, 49, 67, qrModuleDots(line.qr)) // tamaño del módulo (que quepa en el papel)
                cmd(0x1D, 0x28, 0x6B, 3, 0, 49, 69, 49) // corrección M
                val len = data.size + 3
                cmd(0x1D, 0x28, 0x6B, len and 0xFF, len shr 8, 49, 80, 48)
                out.write(data)
                cmd(0x1D, 0x28, 0x6B, 3, 0, 49, 81, 48) // imprimir
                out.write(0x0A)
                continue
            }
            if (line.barcode != null) {
                val data = ("{B" + stripAccents(line.barcode)).toByteArray(Charsets.US_ASCII)
                cmd(0x1D, 0x68, 64)                        // alto: 64 puntos (8 mm)
                cmd(0x1D, 0x77, barcodeModuleDots(line.barcode)) // ancho de cada barra (que quepa en el papel)
                cmd(0x1D, 0x48, 0)                         // sin texto (lo imprimimos aparte)
                cmd(0x1D, 0x6B, 73, data.size)             // Code 128
                out.write(data)
                out.write(0x0A)
                continue
            }
            when (line.style) {
                Style.Normal -> { cmd(0x1B, 0x45, 0); cmd(0x1D, 0x21, 0x00) }
                Style.Bold -> { cmd(0x1B, 0x45, 1); cmd(0x1D, 0x21, 0x00) }
                Style.Big -> { cmd(0x1B, 0x45, 1); cmd(0x1D, 0x21, 0x11) }
                Style.Tall -> { cmd(0x1B, 0x45, 1); cmd(0x1D, 0x21, 0x01) }
            }
            // La franja negra se imprime en blanco sobre negro y ocupa todo el ancho (alineada a la izquierda, ya con espacios).
            // Solo el alto de la letra: NO se le ponen filas de puntos todo negras arriba y abajo. Negro sólido de lado a
            // lado hace que muchas impresoras baratas se queden sin corriente y se reinicien a mitad del ticket (se corta, o
            // el siguiente sale con letras raras donde va el logo). Pasó en la 1.99.0.
            if (line.tight && !line.inverse) cmd(0x1B, 0x33, if (line.style == Style.Normal || line.style == Style.Bold) 24 else 48)
            val body = if (line.inverse) { cmd(0x1B, 0x61, 0); cmd(0x1D, 0x42, 1); aligned(line) } else line.text
            val text = if (cp850 != null) printable(body, cp850) else stripAccents(printable(body))
            out.write(text.toByteArray(cp850 ?: Charsets.US_ASCII))
            if (line.inverse) cmd(0x1D, 0x42, 0)
            out.write(0x0A)
            if (line.tight && !line.inverse && lines.getOrNull(i + 1)?.tight != true) cmd(0x1B, 0x32)
        }
        cmd(0x1B, 0x45, 0); cmd(0x1D, 0x21, 0x00); cmd(0x1B, 0x61, 0)
        cmd(0x1B, 0x64, 4) // avanzar papel
        if (cut) cmd(0x1D, 0x56, 0x42, 0x00) // corte parcial
        if (openDrawer) cmd(0x1B, 0x70, 0x00, 0x19, 0xFA)
        return out.toByteArray()
    }

    companion object {
        /**
         * Puntos negros de más arriba y abajo de las letras de una franja en la vista previa: 0, igual que en la impresora
         * (el negro sólido de lado a lado reiniciaba impresoras a mitad del ticket).
         */
        const val BAND_PAD_DOTS = 0

        /**
         * Cómo llegó el equipo, como sale en el comprobante: "Llega con daño: Pantalla, Tapa trasera rayada",
         * "Funciona: Enciende, Táctil, Face ID" y "Deja: SIM, Funda, Protector". Incluye lo agregado con "+ Otro".
         * Las órdenes de antes (con "✗ Sin humedad") salen igual: "Mojado".
         */
        fun repairConditionLines(conditionText: String, accessories: String): List<String> = buildList {
            com.vitrinapos.data.Condition.damageLine(conditionText)?.let { add(it) }
            com.vitrinapos.data.Condition.workingLine(conditionText)?.let { add(it) }
            val acc = com.vitrinapos.data.Accessories.parse(accessories)
            if (acc.isNotEmpty()) add("Deja: ${acc.joinToString(", ")}")
        }

        /** Signos que la impresora no tiene en su tabla de letras: se cambian por uno parecido. */
        fun printable(s: String): String = s.map { c ->
            when (c) { '✗', '✕', '✘' -> 'x'; '✓', '✔' -> '+'; '–', '—' -> '-'; '“', '”' -> '"'; '‘', '’' -> '\''; '…' -> '.'; '•' -> '-'; else -> c }
        }.joinToString("")

        /**
         * Igual que [printable] y, además, lo que no está en la tabla de letras de la impresora ([charset], PC850)
         * se cambia por la letra sin acento o por "?" (un emoji en un nombre no deja basura en el papel).
         */
        fun printable(s: String, charset: Charset): String {
            val enc = charset.newEncoder()
            return printable(s).map { c -> if (enc.canEncode(c)) c.toString() else stripAccents(c.toString()) }.joinToString("")
        }

        fun stripAccents(s: String): String {
            val n = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
            return n.map { c ->
                when (c) {
                    '¡' -> '!'; '¿' -> '?'; '·' -> '-'; '–', '—' -> '-'; '“', '”' -> '"'; '‘', '’' -> '\''
                    // El recuadro del total ("Total en recuadro") sin la tabla de letras: +---+ y |.
                    '┌', '┐', '└', '┘' -> '+'; '─' -> '-'; '│' -> '|'
                    else -> if (c.code < 128) c else '?'
                }
            }.joinToString("")
        }

        /**
         * Parte el texto en líneas de [width] letras por palabras. Los espacios del principio se respetan (sangría) y
         * las líneas que siguen llevan [hang] espacios más. Una palabra más larga que la línea (un enlace) se parte.
         */
        fun wrap(text: String, width: Int, hang: Int = 0): List<String> {
            if (text.isBlank()) return listOf("")
            val out = mutableListOf<String>()
            text.split('\n').forEach { para ->
                val lead = para.takeWhile { it == ' ' }.length.coerceAtMost(width / 2)
                // Los espacios dobles dentro del texto se respetan ("De:   ____" alineado con "Para: ____").
                val words = para.trimStart(' ').split(' ')
                if (words.all { it.isEmpty() }) { out += ""; return@forEach }
                val next = " ".repeat((lead + hang).coerceAtMost(width / 2))
                var prefix = " ".repeat(lead)
                var line = ""
                fun flush() { out += (prefix + line).trimEnd(); line = ""; prefix = next }
                words.forEach { word ->
                    if (word.isEmpty()) { if (line.isNotEmpty() && line.length < width - prefix.length) line += " "; return@forEach }
                    if (line.isNotEmpty() && line.length + 1 + word.length <= width - prefix.length) { line += " $word"; return@forEach }
                    if (line.isNotEmpty()) flush()
                    var w = word
                    while (w.length > width - prefix.length) {
                        val room = width - prefix.length
                        line = w.take(room); w = w.drop(room); flush()
                    }
                    line = w
                }
                if (line.isNotEmpty()) flush()
            }
            return out
        }

        /** Ticket vacío con el ancho del papel y el diseño elegidos en Configuración. */
        fun of(s: AppSettings) = Ticket(s.ticketChars, Design.of(s.ticketDesign), s.ticketAscii)

        /** El total de una venta ya cobrada: el ticket se entrega cuando el cliente pagó. */
        const val PAID = "TOTAL PAGADO"
        /** El total cuando queda algo por cobrar (venta a crédito o fiao con saldo pendiente). */
        const val DUE = "TOTAL A PAGAR"

        /**
         * Cómo se llama el total en el ticket de venta: "TOTAL A PAGAR" si queda saldo pendiente, "TOTAL" en una venta
         * anulada, en una nota de crédito o débito y cuando el seguro cubre una parte (ahí lo que paga el cliente va
         * aparte), y "TOTAL PAGADO" en lo demás (el cliente ya pagó).
         */
        fun totalLabel(sale: Sale, ecf: com.vitrinapos.db.EcfDoc? = null): String = when {
            sale.status != "OK" -> "TOTAL"
            ecf != null && ecf.type.toInt() in listOf(com.vitrinapos.fiscal.EcfType.NOTA_CREDITO.code, com.vitrinapos.fiscal.EcfType.NOTA_DEBITO.code) -> "TOTAL"
            sale.balance > 0 -> DUE
            sale.insured > 0 -> "TOTAL"
            else -> PAID
        }

        /**
         * ITBIS cobrado en cada artículo (el diseño "Detallado"), en el mismo orden que [items]: sobre lo que se
         * cobró de verdad (el precio con la oferta y la parte del descuento de toda la venta), con su tasa (18 %, 16 % o 0
         * si es exento), incluido en el precio o sumado aparte como la venta. Cada línea se redondea; lo que falte o sobre
         * por el redondeo lo absorbe, dentro de cada tasa, la línea con más ITBIS de esa tasa. Así la columna suma
         * exactamente el ITBIS de cada tasa que sale en los totales, y entre todas el ITBIS de la venta ([Sale.tax]).
         */
        fun lineTaxes(s: AppSettings, sale: Sale, items: List<SaleItem>): List<Long> {
            if (sale.tax == 0L || items.isEmpty()) return items.map { 0L }
            fun rateOf(it: SaleItem) = com.vitrinapos.data.Itbis.lineRate(it.taxable == 1L, it.taxRate, s.taxRate)
            val included = sale.taxIncluded == 1L
            val inputs = items.map { com.vitrinapos.data.LineInput(it.qty, it.price, it.taxable == 1L, it.taxRate) }
            val gross = inputs.sumOf { it.amount }
            val factor = if (gross == 0L) 0.0 else (gross - sale.discount.coerceIn(0, gross)).toDouble() / gross
            val out = items.mapIndexed { i, it ->
                val r = rateOf(it) / 100.0
                val adj = inputs[i].amount * factor
                if (r <= 0) 0L else Math.round(if (included) adj - adj / (1 + r) else adj * r)
            }.toMutableList()
            // Lo que suma cada tasa en los totales (el de la venta: el ITBIS guardado manda).
            val target = com.vitrinapos.data.Totals.compute(inputs, sale.discount, s.taxRate, included).byRate.toMutableMap()
            val diff = sale.tax - target.values.sum()
            if (diff != 0L) target.maxByOrNull { it.value }?.key?.let { k -> target[k] = target.getValue(k) + diff }
            for ((rate, want) in target) {
                val idx = items.indices.filter { rateOf(items[it]) == rate }
                val biggest = idx.maxByOrNull { out[it] } ?: continue
                out[biggest] += want - idx.sumOf { out[it] }
            }
            return out
        }

        /** Número de la venta como sale en el ticket y en su código de barras: V0123. */
        fun saleCode(number: Long) = "V" + number.toString().padStart(4, '0')

        /** Lee el código de barras de un ticket (V0123) y devuelve el número de la venta, o null si no es uno. */
        fun parseSaleCode(text: String): Long? = Regex("^[Vv]#?0*(\\d{1,9})$").find(text.trim())?.groupValues?.get(1)?.toLongOrNull()

        fun forSale(
            s: AppSettings, sale: Sale, items: List<SaleItem>, reprint: Boolean = false, repair: com.vitrinapos.db.RepairOrder? = null,
            ecf: com.vitrinapos.db.EcfDoc? = null, branch: com.vitrinapos.db.Branch? = null,
            insurance: com.vitrinapos.db.InsuranceAuth? = null,
            /** Formas de pago de la venta (pago combinado): cada una con su monto. Vacío = como antes, con la forma de la venta. */
            pays: List<com.vitrinapos.db.SalePay> = emptyList(),
            /** Unidad de los productos que se venden por peso (id → "lb"): la cantidad sale "1.250 lb x 320.00/lb". */
            units: Map<Long, String> = emptyMap(),
            /** Áreas del negocio: el área debajo del nombre ("Ferretería" o "Colmado y Ferretería"); vacío = no sale. */
            area: String = "",
            /** Áreas del negocio: la caja que cobró ("Caja 2"), al pie con quién atendió; vacío = no sale. */
            station: String = "",
            /** Saldo a favor: los movimientos del saldo del cliente con esta venta (lo usado y el cambio guardado). */
            credits: List<com.vitrinapos.db.ClientCredit> = emptyList(),
            /** Puntos para clientes: lo que ganó, usó y le quedó con esta venta (null = no movió puntos). */
            points: com.vitrinapos.data.Loyalty.SaleInfo? = null,
            /** Ticket de prueba (Configuración): dice "TICKET DE PRUEBA" en vez de "TICKET DE VENTA". */
            sample: Boolean = false,
            /** Envases retornables (74): los depósitos, lo que trajo el cliente y lo que le queda (aparte de la venta). */
            envases: com.vitrinapos.data.EnvaseTicket? = null,
            /** Cambiar por otro producto (84): los vales de cambio con que se pagó ("Cambio venta #128  -450.00"). */
            changes: List<ChangeLine> = emptyList(),
            /**
             * Cobrar juntos varios equipos (85): las órdenes de esta venta. Con dos o más, el ticket va por equipo ("EQUIPO 1 ·
             * OUKITEL C61 Pro (REP-0009)", sus líneas, su abono y su garantía) y [repair] no se usa. Con una sola, como siempre.
             */
            repairs: List<com.vitrinapos.db.RepairOrder> = emptyList(),
            /** Los abonos de cada orden (por su id), para el ticket por equipo. */
            deposits: Map<Long, List<com.vitrinapos.data.RepairDeposit>> = emptyMap(),
        ): Ticket {
            val t = of(s)
            val d = t.design
            val modern = d == Design.MODERN
            val narrow = t.width < 48
            header(t, s, fiscal = ecf != null, branch = branch, sale = true)
            if (area.isNotBlank()) t.center("— $area —", Style.Bold)
            if (modern) t.blank() else t.majorRule()
            if (ecf != null) fiscalHead(t, ecf)
            else if (modern) { t.band(if (sample) "TICKET DE PRUEBA" else "TICKET DE VENTA"); t.blank() }
            else if (sample) t.center("TICKET DE PRUEBA", Style.Bold)
            if (sample) {
                t.center("Diseño ${d.number}: ${d.title} · Papel ${s.paperWidthMm} mm")
                t.center("Acentos: á é í ó ú ñ Ñ ¿? ¡!")
                if (modern) t.blank() else t.rule()
            }
            // Cobrar juntos (85): varias órdenes en la misma venta.
            val together = repairs.size >= 2
            if (together) {
                t.title("COMPROBANTE DE ENTREGA")
                t.center("Entrega de ${repairs.size} equipos", Style.Bold)
                if (modern) t.blank() else t.rule()
            }
            if (repair != null && !together) {
                t.title("COMPROBANTE DE ENTREGA")
                t.center(com.vitrinapos.data.repairCode(repair.number), Style.Big)
                t.left("Equipo: ${com.vitrinapos.data.DeviceTypes.label(repair.deviceType)} ${listOf(repair.brand, repair.model).filter { it.isNotBlank() }.joinToString(" ")}".trim())
                if (repair.serial.isNotBlank()) t.left("${if (repair.deviceType == com.vitrinapos.data.DeviceTypes.PHONE) "IMEI" else "Serie"}: ${repair.serial}")
                t.left("Recibido: ${Time.date(repair.createdAt)}")
                if (modern) t.blank() else t.rule()
            }
            // Datos de la venta.
            val number = if (sale.number < 0) "P${-sale.number}" else "#" + sale.number.toString().padStart(4, '0')
            val client = ecf?.buyerName?.ifBlank { null } ?: sale.clientName
            val seller = sale.userName.ifBlank { s.sellerName }
            val date = Time.dateTime(sale.createdAt)
            // Venta al por mayor (85): "Venta por mayor" debajo del cliente (sin ella, el ticket queda igual que siempre).
            val wholesale = sale.wholesale == 1L
            when (d) {
                Design.MODERN -> {
                    t.kv("Venta", number); t.kv("Fecha", date); t.kv("Cliente", client)
                    if (wholesale) t.kv("Precio", "Por mayor")
                    if (seller.isNotBlank()) t.kv("Atendió", seller)
                }
                // Compacto: el número y la fecha en una línea; el cliente y quién atendió en otra.
                Design.COMPACT -> {
                    if (number.length + date.length + 1 <= t.width) t.pair(number, date) else { t.pair(number, Time.date(sale.createdAt)); t.pair("Hora", Time.time(sale.createdAt)) }
                    t.left(listOfNotNull("Cliente: $client", seller.takeIf { it.isNotBlank() }?.let { "Atendió: $it" }).joinToString(" · "))
                    if (wholesale) t.left("Venta por mayor")
                }
                // Elegante: todo centrado, entre dos líneas dobles.
                Design.ELEGANT -> {
                    val head = "Venta $number · $date"
                    if (head.length <= t.width) t.center(head) else { t.center("Venta $number"); t.center(date) }
                    t.center("Cliente: $client")
                    if (wholesale) t.center("Venta por mayor")
                    if (seller.isNotBlank()) t.center("Atendió: $seller")
                    t.majorRule()
                }
                // Factura: la venta, la fecha, el cliente y quién atendió dentro de un cuadro de signos.
                Design.INVOICE -> {
                    val head = "Venta $number"
                    val inner = t.width - 4
                    t.box(buildList {
                        if (head.length + date.length + 1 <= inner) add(head to date) else { add(head to Time.date(sale.createdAt)); add("Hora" to Time.time(sale.createdAt)) }
                        add("Cliente: $client" to "")
                        if (wholesale) add("Venta por mayor" to "")
                        if (seller.isNotBlank()) add("Atendió: $seller" to "")
                    })
                }
                // Supermercado: todo en mayúsculas, como la caja del súper.
                Design.MARKET -> {
                    val head = "TICKET $number"
                    if (head.length + date.length + 1 <= t.width) t.pair(head, date) else { t.pair(head, Time.date(sale.createdAt)); t.pair("HORA", Time.time(sale.createdAt)) }
                    t.left("CLIENTE: ${client.uppercase()}")
                    if (wholesale) t.left("VENTA POR MAYOR")
                    if (seller.isNotBlank()) t.left("LE ATENDIÓ: ${seller.uppercase()}")
                }
                else -> {
                    val head = "Venta $number"
                    if (head.length + date.length + 1 <= t.width) t.pair(head, date) else { t.pair(head, Time.date(sale.createdAt)); t.pair("Hora", Time.time(sale.createdAt)) }
                    t.left("Cliente: $client")
                    if (wholesale) t.left("Venta por mayor")
                    if (seller.isNotBlank()) t.left("Atendió: $seller")
                }
            }
            if (sale.number < 0) t.center("Venta sin conexión: el número final se asigna al sincronizar")
            if (reprint) t.center("*** COPIA ***", Style.Bold)
            if (sale.status != "OK") t.center("*** VENTA ANULADA ***", Style.Bold)
            // ITBIS de cada artículo: con más de una tasa (18 %, 16 % o exento) cada línea lleva su letra G, R o E.
            fun rateOf(it: SaleItem) = com.vitrinapos.data.Itbis.lineRate(it.taxable == 1L, it.taxRate, s.taxRate)
            val mixed = com.vitrinapos.data.Itbis.mixed(items.map(::rateOf))
            fun mark(it: SaleItem) = if (mixed) " " + com.vitrinapos.data.Itbis.letter(rateOf(it)) else ""
            // Artículos. En farmacia, los exentos de ITBIS (medicamentos) llevan (E), como en la factura.
            val markExempt = !mixed && s.modInsurance && items.any { it.taxable == 0L }
            // Venta al por mayor: la línea que fue por mayor lleva "(mayor)".
            fun itemName(it: SaleItem) = (if (markExempt && it.taxable == 0L) "${it.name} (E)" else it.name) + if (it.wholesale > 0) " (mayor)" else ""
            // Venta por peso: la cantidad con sus 3 decimales y la unidad.
            fun weightUnit(it: SaleItem) = it.productId?.let { id -> units[id] }?.takeIf { u -> com.vitrinapos.data.Scale.isWeight(u) && it.packQty == 1.0 }
            // Ofertas y descuentos: el artículo va con el precio normal y debajo lo rebajado ("Descuento 10 %  -50.00" u "Oferta").
            fun cutOf(it: SaleItem) = if (it.listPrice > it.price && it.price > 0) Math.round((it.listPrice - it.price) * it.qty) else 0L
            fun unitOf(it: SaleItem) = if (cutOf(it) > 0) it.listPrice else it.price
            fun byWeight(it: SaleItem) = weightUnit(it)?.let { u -> "${com.vitrinapos.data.Scale.fmt3(it.qty)} $u x ${Money.plain(unitOf(it))}/$u" }
            if (modern) { t.blank(); t.band("ARTÍCULOS", Align.Left) } else if (d != Design.ELEGANT) t.rule()
            // 80 mm: columnas CANT · DESCRIPCIÓN · IMPORTE. Las columnas se ensanchan si una cantidad (1.255 lb) o un importe
            // grande no caben, para no cortar ningún número.
            fun amountOf(it: SaleItem) = Money.plain(Math.round(it.qty * it.price) + cutOf(it)) + mark(it)
            // Servicios con precio y costo al vender: el detalle debajo ("Samsung A15 · IMEI …4567"; el IMEI con sus 4 últimos).
            fun detailOf(it: SaleItem) = com.vitrinapos.data.SaleDetail.mask(it.detail).ifBlank { null }
            // Lo de debajo de cada artículo (oferta, detalle e IMEI), con sangría.
            // [pad]: dos espacios a la derecha del importe rebajado, donde los importes llevan su letra (G, R, E).
            fun extras(it: SaleItem, ind: Int, pad: Boolean = mixed) {
                cutOf(it).takeIf { c -> c > 0 }?.let { c ->
                    // Promociones (74): su letrero ("Promo lleva 3 paga 2", "Combo desayuno", "Cupón BIENVENIDO").
                    t.pair(" ".repeat(ind) + (if (it.promo.isNotBlank()) it.promo else if (it.listPct in 1..100) "Descuento ${it.listPct} %" else "Oferta"), "-" + Money.plain(c) + (if (pad) "  " else ""))
                }
                detailOf(it)?.let { x -> t.indented(ind, x) }
                it.serials.split(',').filter { sn -> sn.isNotBlank() }.forEach { sn -> t.indented(ind, "IMEI: ${sn.trim()}") }
            }
            fun qtyLine(it: SaleItem) = byWeight(it) ?: "${it.qty.fmtQty()} x ${Money.plain(unitOf(it))}"
            // Cobrar juntos (85): los artículos por equipo, cada grupo con su encabezado, su abono y su garantía. Una sola
            // reparación (o una venta normal): un solo grupo sin encabezado, igual que siempre.
            val groups: List<Pair<com.vitrinapos.db.RepairOrder?, List<SaleItem>>> =
                if (together) com.vitrinapos.data.RepairsTogether.groups(items.map { com.vitrinapos.data.RepairsTogether.Item(it, it.name, it.code) }, repairs)
                else listOf(null to items)
            fun groupHead(i: Int, o: com.vitrinapos.db.RepairOrder) {
                if (i > 0) t.blank()
                t.left("EQUIPO ${i + 1} · ${o.deviceName} (${com.vitrinapos.data.repairCode(o.number)})", Style.Bold)
            }
            fun groupFoot(o: com.vitrinapos.db.RepairOrder) {
                val ds = deposits[o.id].orEmpty()
                // El abono ya está descontado en la línea de la orden ("· menos abono REP-…"): aquí se dice de cuándo es.
                if (ds.isNotEmpty()) ds.forEach { d -> t.indented(2, "Abono del ${com.vitrinapos.data.RepairDeposits.dmy(d.day)}: ${Money.plain(d.amount)} (ya descontado)") }
                else if (o.deposit > 0) t.indented(2, "Abono: ${Money.plain(o.deposit)} (ya descontado)")
                val until = o.deliveredAt?.takeIf { o.warrantyDays > 0 }?.let { Time.addDays(Time.startOfDay(it), o.warrantyDays.toInt()) }
                t.indented(2, if (until != null) "Garantía: ${o.warrantyDays} días, hasta ${Time.date(until)}" else "Sin garantía")
            }
            fun eachGroup(body: (List<SaleItem>) -> Unit) = groups.forEachIndexed { i, (o, list) ->
                if (o != null) groupHead(i, o)
                body(list)
                if (o != null) groupFoot(o)
            }
            val qtyW = (items.maxOfOrNull { it.qty.fmtQty().length } ?: 0).coerceAtLeast(4)
            val amountW = (items.maxOfOrNull { amountOf(it).length } ?: 0).coerceAtLeast(if (mixed) 14 else 12)
            val nameW = t.width - qtyW - 2 - amountW
            val columns = d == Design.CLASSIC || d == Design.BOXED || d == Design.SOCIAL
            // El código y el precio de cada uno, debajo del artículo (columnas de 80 mm).
            fun codeLine(it: SaleItem) = listOfNotNull(it.code.takeIf { c -> c.isNotBlank() }, byWeight(it) ?: "${Money.plain(unitOf(it))} c/u".takeIf { _ -> it.qty != 1.0 || it.code.isNotBlank() })
            // Factura (80 mm): CANT · DESCRIPCIÓN · PRECIO · IMPORTE.
            val invPriceW = (items.maxOfOrNull { Money.plain(unitOf(it)).length } ?: 0).coerceAtLeast("PRECIO".length)
            val invAmountW = (items.maxOfOrNull { amountOf(it).length } ?: 0).coerceAtLeast("IMPORTE".length + if (mixed) 2 else 0)
            val invNameW = t.width - qtyW - invPriceW - invAmountW - 3
            when {
                // Detallado: lo que se cobró de ITBIS en cada artículo, en su columna (ver [lineTaxes]).
                d == Design.DETAILED -> {
                    val taxes = lineTaxes(s, sale, items)
                    // Exento: "E". Con más de una tasa, el ITBIS lleva su letra ("6.90 R"), como en la leyenda del final.
                    fun taxText(i: Int): String {
                        val r = rateOf(items[i])
                        return if (items[i].taxable == 0L) "E" else Money.plain(taxes[i]) + if (mixed && r > 0) " " + com.vitrinapos.data.Itbis.letter(r) else ""
                    }
                    fun plain(it: SaleItem) = Money.plain(Math.round(it.qty * it.price) + cutOf(it))
                    val taxHead = s.taxName.uppercase()
                    val tW = maxOf(taxHead.length, items.indices.maxOfOrNull { taxText(it).length } ?: 0)
                    val aW = maxOf("IMPORTE".length, items.maxOfOrNull { plain(it).length } ?: 0)
                    val nW = t.width - qtyW - tW - aW - 3
                    if (!narrow && nW >= 12) {
                        // 80 mm: CANT · DESCRIPCIÓN · ITBIS · IMPORTE.
                        fun row(q: String, n: String, x: String, a: String, style: Style = Style.Normal) =
                            t.raw(q.padStart(qtyW) + " " + n.padEnd(nW) + " " + x.padStart(tW) + " " + a.padStart(aW), style)
                        row("CANT", "DESCRIPCIÓN", taxHead, "IMPORTE", Style.Bold)
                        t.separator('-')
                        eachGroup { list -> list.forEach { it -> val i = items.indexOfFirst { x -> x === it }
                            val names = wrap(itemName(it), nW)
                            row(it.qty.fmtQty(), names.first(), taxText(i), plain(it))
                            names.drop(1).forEach { n -> t.raw(" ".repeat(qtyW + 1) + n) }
                            val detail = codeLine(it)
                            if (detail.isNotEmpty()) t.indented(qtyW + 1, detail.joinToString(" · "))
                            extras(it, qtyW + 1, pad = false)
                        } }
                    } else {
                        // 58 mm: la descripción en su línea y debajo cantidad x precio, el ITBIS y el importe.
                        val room = t.width - tW - aW - 2
                        fun row(l: String, x: String, a: String, style: Style = Style.Normal) =
                            t.raw(l.padEnd(room.coerceAtLeast(0)) + " " + x.padStart(tW) + " " + a.padStart(aW), style)
                        t.left("DESCRIPCIÓN", Style.Bold)
                        row(if (room >= 13) "CANT x PRECIO" else "CANT", taxHead, "IMPORTE", Style.Bold)
                        t.separator('-')
                        eachGroup { list -> list.forEach { it -> val i = items.indexOfFirst { x -> x === it }
                            t.left(itemName(it), hang = 0)
                            val q = "  " + qtyLine(it)
                            if (q.length <= room) row(q, taxText(i), plain(it)) else { t.indented(2, qtyLine(it)); row("", taxText(i), plain(it)) }
                            extras(it, 2, pad = false)
                        } }
                    }
                }
                d == Design.INVOICE && !narrow && invNameW >= 12 -> {
                    fun row(q: String, n: String, p: String, a: String, style: Style = Style.Normal) =
                        t.raw(q.padStart(qtyW) + " " + n.padEnd(invNameW) + " " + p.padStart(invPriceW) + " " + a.padStart(invAmountW), style)
                    row("CANT", "DESCRIPCIÓN", "PRECIO", "IMPORTE" + if (mixed) "  " else "", Style.Bold)
                    t.separator('-')
                    eachGroup { list -> list.forEach {
                        val names = wrap(itemName(it), invNameW)
                        row(it.qty.fmtQty(), names.first(), Money.plain(unitOf(it)), amountOf(it))
                        names.drop(1).forEach { n -> t.raw(" ".repeat(qtyW + 1) + n) }
                        // Debajo, el código y, en los de peso, la cantidad con su unidad.
                        val under = listOfNotNull(it.code.takeIf { c -> c.isNotBlank() }, byWeight(it))
                        if (under.isNotEmpty()) t.indented(qtyW + 1, under.joinToString(" · "))
                        extras(it, qtyW + 1)
                    } }
                }
                // Punteado: "Cargador tipo C ........ 550.00" y, si son varios, la cantidad debajo.
                d == Design.DOTTED -> eachGroup { list -> list.forEach {
                    t.pair(itemName(it), amountOf(it))
                    if (it.qty != 1.0 || byWeight(it) != null) t.indented(2, qtyLine(it))
                    extras(it, 2)
                } }
                // Supermercado: arriba "2 @ 275.00" (si son varios), el nombre en mayúsculas con su importe y el código debajo.
                d == Design.MARKET -> eachGroup { list -> list.forEach {
                    (byWeight(it) ?: "${it.qty.fmtQty()} @ ${Money.plain(unitOf(it))}".takeIf { _ -> it.qty != 1.0 })?.let { q -> t.indented(2, q) }
                    t.pair(itemName(it).uppercase(), amountOf(it))
                    if (it.code.isNotBlank()) t.indented(2, "CÓD. ${it.code}")
                    extras(it, 2)
                } }
                // Ultraligero: como Minimal, sin negritas.
                d == Design.LIGHT -> eachGroup { list -> list.forEach {
                    t.pair(itemName(it), amountOf(it))
                    if (it.qty != 1.0 || byWeight(it) != null) t.indented(2, qtyLine(it))
                    extras(it, 2)
                } }
                columns && !narrow && nameW >= 14 -> {
                    // Debajo de cada artículo, el código y el precio de cada uno.
                    t.pair("CANT".padEnd(qtyW + 1) + "DESCRIPCIÓN", "IMPORTE" + (if (mixed) "  " else ""), Style.Bold)
                    val pad = " ".repeat(qtyW + 2)
                    eachGroup { list -> list.forEach {
                        val names = wrap(itemName(it), nameW)
                        t.raw(it.qty.fmtQty().padStart(qtyW) + "  " + names.first().padEnd(nameW) + amountOf(it).padStart(amountW))
                        names.drop(1).forEach { n -> t.raw(pad + n) }
                        val detail = codeLine(it)
                        if (detail.isNotEmpty()) t.indented(qtyW + 2, detail.joinToString(" · "))
                        extras(it, qtyW + 2)
                    } }
                }
                // Clásico: "2 Cargador tipo C ...... 550.00" en una línea.
                d == Design.DASHED -> eachGroup { list -> list.forEach {
                    t.pair("${it.qty.fmtQty()} ${itemName(it)}", amountOf(it))
                    byWeight(it)?.let { w -> t.indented(2, w) }
                    extras(it, 2)
                } }
                // Compacto: una línea por artículo ("2 x Cargador tipo C ... 550.00").
                d == Design.COMPACT -> eachGroup { list -> list.forEach {
                    val q = byWeight(it)?.let { "" } ?: if (it.qty != 1.0) "${it.qty.fmtQty()} x " else ""
                    t.pair(q + itemName(it), amountOf(it))
                    byWeight(it)?.let { w -> t.indented(2, w) }
                    extras(it, 2)
                } }
                // Minimal: el nombre con su importe y, si son varios, la cantidad debajo.
                d == Design.MINIMAL -> eachGroup { list -> list.forEach {
                    t.pair(itemName(it), amountOf(it))
                    if (it.qty != 1.0 || byWeight(it) != null) t.indented(2, qtyLine(it))
                    extras(it, 2)
                } }
                // Letra grande: el nombre y la cantidad con su importe en letra de doble alto.
                d == Design.LARGE -> eachGroup { list -> list.forEach {
                    t.left(itemName(it), Style.Tall, hang = 0)
                    t.pair("  " + qtyLine(it), amountOf(it), Style.Tall)
                    extras(it, 2)
                } }
                else -> {
                    // 58 mm, Moderno, Elegante y Con ahorro: el nombre completo y debajo cantidad x precio con su importe.
                    if (columns || d == Design.INVOICE) t.pair("DESCRIPCIÓN", "IMPORTE", Style.Bold)
                    eachGroup { list -> list.forEach {
                        t.left(itemName(it), if (modern) Style.Bold else Style.Normal, hang = 0)
                        t.pair("  " + qtyLine(it), amountOf(it))
                        extras(it, 2)
                    } }
                }
            }
            if (modern) t.separator('.') else t.rule()
            // "TOTAL PAGADO" (ya cobrada), "TOTAL A PAGAR" (queda saldo) o "TOTAL".
            val label = totalLabel(sale, ecf)
            if (mixed || d == Design.DETAILED) {
                // El ITBIS de cada tasa (cuadra con el de la venta) y lo exento.
                val calc = com.vitrinapos.data.Totals.compute(items.map { com.vitrinapos.data.LineInput(it.qty, it.price, it.taxable == 1L, it.taxRate) },
                    sale.discount, s.taxRate, sale.taxIncluded == 1L)
                val byRate = calc.byRate.toMutableMap()
                val diff = sale.tax - byRate.values.sum()
                if (diff != 0L) byRate.maxByOrNull { it.value }?.key?.let { k -> byRate[k] = byRate.getValue(k) + diff }
                totals(t, s, sale.gross, sale.discount, sale.tax, sale.total, sale.taxIncluded == 1L, byRate, calc.exempt, label = label, mixed = mixed)
            } else totals(t, s, sale.gross, sale.discount, sale.tax, sale.total, sale.taxIncluded == 1L, rate = items.firstOrNull()?.let(::rateOf)?.takeIf { it > 0 }, label = label)
            // Ofertas y descuentos: lo que se ahorró el cliente con todas las rebajas de la venta ("Con ahorro": en una franja negra).
            // El descuento de la venta (el de todo el carrito) ya sale en los totales: aquí no se suma.
            val saved = items.sumOf(::cutOf)
            if (saved > 0) {
                if (d == Design.SAVINGS) t.band("Ahorraste ${Money.format(saved, s.currencySymbol)}")
                else if (d == Design.ELEGANT) t.center("Ahorraste ${Money.format(saved, s.currencySymbol)}", Style.Bold)
                else t.pair("Ahorraste", Money.plain(saved), Style.Bold)
            }
            // Venta al por mayor: lo que se ahorró por comprar al por mayor (la diferencia con el precio de detalle).
            val wholesaleSaved = items.sumOf { if (it.wholesale > 0 && it.retailPrice > it.price) Math.round((it.retailPrice - it.price) * it.qty) else 0L }
            if (wholesaleSaved > 0) {
                val text = "Ahorró ${Money.format(wholesaleSaved, s.currencySymbol)} por comprar al por mayor"
                if (d == Design.SAVINGS) t.band(text) else t.center(text, if (d == Design.LIGHT) Style.Normal else Style.Bold)
            }
            // Farmacia: lo que cubre el seguro y lo que paga el cliente (1.72).
            val ins = insurance?.takeIf { sale.insured > 0 }
            if (ins != null) {
                if (modern) t.separator('.') else t.rule()
                t.pair("Cubre ${ins.insurerName.uppercase()}", "-" + Money.plain(sale.insured))
                t.left("Afiliado ${ins.affiliate}")
                t.left("Autorización ${ins.authCode}")
                t.pair("PAGA EL CLIENTE", Money.plain(sale.total - sale.insured), Style.Bold)
            }
            // Envases retornables: el depósito no es venta; va aparte, después del total de la venta.
            envases?.let { t.envaseBlock(s, it, sale.total - sale.insured) }
            // Pago.
            val units = items.sumOf { it.qty }
            val parts = pays.filter { it.amount > 0 }
            // Saldo a favor: lo que se pagó con el saldo del cliente y el cambio que se quedó como saldo.
            val kept = credits.filter { it.kind == com.vitrinapos.data.ClientCredits.CHANGE }.sumOf { it.amount }
            if (sale.creditPaid > 0) t.pair("Pagado con saldo a favor", Money.plain(sale.creditPaid))
            // Cambiar por otro producto: lo que pagó el vale va primero, como un pago más.
            changes.forEach { c -> t.pair(c.label, "-" + Money.plain(c.amount)); if (c.note.isNotBlank()) t.indented(2, c.note) }
            if ((points?.usedMoney ?: 0) > 0) t.pair("Pagado con puntos", "-" + Money.plain(points!!.usedMoney))
            if (parts.size > 1) {
                // Pago combinado: cada forma con su monto; el vuelto sale solo del efectivo.
                t.pair("Forma de pago", "Combinado")
                parts.forEach { p ->
                    t.pair(p.method + (if (p.method == PaymentMethods.TRANSFER && p.ref.isNotBlank()) " ref ${p.ref}" else ""), Money.plain(p.amount))
                    if (p.method == PaymentMethods.CASH) {
                        t.pair("  Recibido", Money.plain(p.received.coerceAtLeast(p.amount)))
                        t.pair(if (modern) "  Su cambio" else "  Vuelto", Money.plain((p.received - p.amount - kept).coerceAtLeast(0)), Style.Bold)
                        if (kept > 0) t.pair("  Cambio a saldo a favor", Money.plain(kept))
                    }
                }
                if (sale.balance > 0) {
                    t.pair("Pendiente", Money.plain(sale.balance), Style.Bold)
                    sale.dueAt?.let { t.pair("Vence", Time.date(it)) }
                }
            } else if (sale.paymentMethod == PaymentMethods.CASH) {
                val paid = "Efectivo ${Money.plain(sale.received)}"
                val change = "Cambio ${Money.plain(sale.changeDue)}"
                when {
                    // Compacto: el pago y el cambio en una línea; Elegante: centrados en una línea.
                    d == Design.COMPACT && paid.length + change.length + 1 <= t.width -> t.pair(paid, change)
                    d == Design.ELEGANT && paid.length + change.length + 3 <= t.width -> t.center("$paid · $change")
                    else -> {
                        t.pair(if (modern) "Pago en efectivo" else "Efectivo", Money.plain(sale.received))
                        t.pair(if (modern) "Su cambio" else "Cambio", Money.plain(sale.changeDue), Style.Bold)
                    }
                }
                if (kept > 0) t.pair("Cambio a saldo a favor", Money.plain(kept))
            } else if (sale.paymentMethod == PaymentMethods.CREDIT) {
                t.pair("Forma de pago", "A crédito")
                if (sale.received > 0) t.pair("Abono inicial", Money.plain(sale.received))
                t.pair("Pendiente", Money.plain(sale.balance), Style.Bold)
                sale.dueAt?.let { t.pair("Vence", Time.date(it)) }
            } else {
                t.pair("Forma de pago", if (sale.paymentMethod == PaymentMethods.GIFT && changes.isNotEmpty() && changes.sumOf { it.amount } >= sale.giftPaid)
                    com.vitrinapos.data.ChangeVouchers.METHOD else sale.paymentMethod)
            }
            changes.map { it.footer }.filter { it.isNotBlank() }.distinct().let { f -> if (f.isNotEmpty()) { if (modern) t.separator('.') else t.rule(); f.forEach { t.center(it) } } }
            // Lo que le queda de saldo a favor al cliente después de esta venta.
            if (sale.creditPaid > 0 || kept > 0) credits.maxByOrNull { it.id }?.let { t.pair("Saldo a favor restante", Money.plain(it.balance), Style.Bold) }
            // Puntos para clientes: "Cliente: María Pérez / Ganó 21 puntos · Usó 1,000 / Tiene 261 puntos (RD$261)".
            points?.let { p ->
                if (modern) t.separator('.') else t.rule()
                val lines = com.vitrinapos.data.Loyalty.ticketLines(p, s.currencySymbol)
                lines.forEachIndexed { i, l -> t.center(l, if (i == lines.lastIndex) Style.Bold else Style.Normal) }
            }
            if (d == Design.ELEGANT) t.center("Artículos: ${units.fmtQty()}") else t.pair("Artículos", units.fmtQty())
            if (!modern) t.majorRule()
            if (ecf != null) fiscalFoot(t, s, ecf)
            if (together) {
                // La garantía de cada equipo ya salió con sus líneas; aquí lo que cubre y la firma.
                if (modern) { t.blank(); t.band("GARANTÍA") } else t.rule()
                if (repairs.any { it.warrantyDays > 0 && it.deliveredAt != null }) t.center("La garantía cubre solo la reparación realizada. No cubre golpes, humedad ni equipos abiertos por terceros.")
                else t.center("Equipos entregados sin reparar: sin garantía.")
                t.blank(); t.blank()
                t.center("______________________________".take(t.width - 4))
                t.center("Recibí conforme")
            }
            if (repair != null && !together) {
                if (modern) { t.blank(); t.band("GARANTÍA") } else t.rule()
                val until = repair.deliveredAt?.takeIf { repair.warrantyDays > 0 }?.let { Time.addDays(Time.startOfDay(it), repair.warrantyDays.toInt()) }
                if (until != null) {
                    t.center("GARANTÍA: ${repair.warrantyDays} DÍAS", Style.Bold)
                    t.center("Válida hasta el ${Time.date(until)}")
                    t.center("Cubre la reparación realizada. No cubre golpes, humedad ni equipos abiertos por terceros.")
                } else {
                    t.center("Equipo entregado sin reparar: sin garantía.")
                }
                t.qr(com.vitrinapos.data.repairCode(repair.number))
                t.blank(); t.blank()
                t.center("______________________________".take(t.width - 4))
                t.center("Recibí conforme")
            }
            if (markExempt) t.center("(E) Exento de ITBIS")
            if (mixed) {
                val present = items.map { com.vitrinapos.data.Itbis.letter(rateOf(it)) }.toSet()
                t.center(listOf("G" to "G = gravado 18%", "R" to "R = reducido 16%", "E" to "E = exento").filter { it.first in present }.joinToString(" · ") { it.second })
            }
            if (ins != null) {
                t.blank(); t.blank()
                t.center("______________________________".take(t.width - 4))
                t.center("Firma del afiliado")
            }
            if ((sale.paymentMethod == PaymentMethods.CREDIT || parts.any { it.method == PaymentMethods.CREDIT }) && !reprint) {
                t.blank(); t.blank()
                t.center("______________________________".take(t.width - 4))
                t.center("Firma del cliente")
                t.center("Reconozco la deuda de esta venta")
            }
            val code = if (s.ticketBarcode && sale.number > 0) saleCode(sale.number) else null
            if (station.isNotBlank()) {
                t.center(listOfNotNull(station, sale.userName.ifBlank { s.sellerName }.takeIf { it.isNotBlank() }?.let { "Le atendió $it" }).joinToString(" · "))
            }
            if (modern) {
                footer(t, s)
                if (code != null) { t.blank(); t.barcode(code) }
            } else {
                if (code != null) { t.blank(); t.barcode(code) }
                footer(t, s)
            }
            if (d == Design.SOCIAL) socialQr(t, s)
            return t
        }

        /**
         * El ticket de muestra de cada diseño (la galería de Configuración): una venta de ejemplo con los datos y el logo del
         * negocio, una oferta y un pago en efectivo. [sample]: con "TICKET DE PRUEBA" (para imprimirla).
         */
        fun sample(s: AppSettings, now: Long = Time.now(), sample: Boolean = false): Ticket {
            val rate = s.taxRate
            fun item(id: Long, name: String, qty: Double, price: Long, list: Long = 0) = SaleItem(
                id = id, saleId = 0, productId = null, name = name, code = "", qty = qty, price = price, cost = 0, taxable = 1, serials = "",
                packQty = 1.0, taxRate = null, areaId = null, listPrice = list, detail = "", listPct = 0L, promo = "", wholesale = 0, retailPrice = 0,
            )
            // Lo que vende su tipo de negocio (un spa ve un masaje, no una funda de celular): ver BusinessCopy.
            val items = com.vitrinapos.data.BusinessCopy.ticketLines(s).mapIndexed { i, l -> item(i + 1L, l.name, l.qty, l.price, list = l.list) }
            val total = items.sumOf { Math.round(it.qty * it.price) }
            val received = (total / 100_000 + 1) * 100_000
            val tax = Math.round(total - total / (1 + rate / 100))
            val sale = Sale(
                id = 0, number = 9, clientId = null, clientName = com.vitrinapos.data.Orders.WALK_IN, gross = total, discount = 0, tax = tax, total = total,
                costTotal = 0, taxIncluded = 1, paymentMethod = PaymentMethods.CASH, received = received, changeDue = received - total, status = "OK",
                quoteId = null, createdAt = now, deviceId = "", userId = null, userName = s.sellerName, branchId = com.vitrinapos.data.MAIN_BRANCH,
                balance = 0, dueAt = null, giftPaid = 0, insured = 0, sellerId = null, sellerName = "", orderId = null, areaId = null, creditPaid = 0, wholesale = 0,
            )
            return forSale(s, sale, items, sample = sample)
        }

        /**
         * Lo que lleva el QR del diseño "Con redes y QR": un enlace tal cual (https://…), "@usuario" (Instagram), un número
         * de teléfono (WhatsApp, wa.me) o una dirección sin https ("facebook.com/mitienda"). Null si está vacío.
         */
        fun qrLink(text: String, country: String = "1"): String? {
            val v = text.trim()
            if (v.isEmpty()) return null
            val digits = v.filter(Char::isDigit)
            return when {
                v.startsWith("http://", true) || v.startsWith("https://", true) -> v
                v.startsWith("@") && v.length > 1 -> "https://instagram.com/" + v.drop(1)
                v.all { it.isDigit() || it in " +-()." } && digits.length >= 10 ->
                    "https://wa.me/" + if (digits.length == 10) country.filter(Char::isDigit) + digits else digits
                '.' in v && ' ' !in v -> "https://$v"
                else -> v
            }
        }

        /** Lo que se dice debajo del QR, según adónde lleva. */
        fun qrCaption(link: String): String = when {
            "wa.me" in link || "whatsapp" in link.lowercase() -> "Escanea y escríbenos por WhatsApp"
            "instagram" in link.lowercase() -> "Escanea y síguenos en Instagram"
            "facebook" in link.lowercase() -> "Escanea y síguenos en Facebook"
            "tiktok" in link.lowercase() -> "Escanea y síguenos en TikTok"
            else -> "Escanea el código con la cámara"
        }

        /** "Con redes y QR": el QR del enlace de Configuración al final, con lo que hace. Sin enlace, nada. */
        private fun socialQr(t: Ticket, s: AppSettings) {
            val link = qrLink(s.ticketQrLink, s.whatsappCountry) ?: return
            t.gap()
            t.qr(link)
            t.center(qrCaption(link))
        }

        /** Comprobante de recepción de un equipo en el taller. */
        /** Corte de caja al cerrar. */
        fun forCashClose(
            s: AppSettings, opened: Long, closed: Long, sm: com.vitrinapos.data.Repository.CashSummary, counted: Long,
            user: String, notes: String, bills: List<Pair<Long, Int>> = emptyList(), branch: com.vitrinapos.db.Branch? = null,
        ): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.rule()
            t.title("CORTE DE CAJA")
            t.pair("Apertura", Time.dateTime(opened))
            t.pair("Cierre", Time.dateTime(closed))
            if (user.isNotBlank()) t.left("Cerró: $user")
            t.rule()
            t.pair("Efectivo inicial", Money.plain(sm.opening))
            t.pair("Ventas en efectivo", Money.plain(sm.cashSales))
            if (sm.ins > 0) t.pair("Entradas", Money.plain(sm.ins))
            if (sm.creditIn > 0) t.pair("Saldo a favor recibido", Money.plain(sm.creditIn))
            if (sm.outs > 0) t.pair("Gastos y retiros", "-" + Money.plain(sm.outs))
            if (sm.creditOut > 0) t.pair("Saldo a favor devuelto", "-" + Money.plain(sm.creditOut))
            if (sm.collected > 0) t.pair("Abonos en efectivo", Money.plain(sm.collected))
            if (sm.refunds > 0) t.pair("Devoluciones", "-" + Money.plain(sm.refunds))
            if (sm.deposits > 0) t.pair("Depositado al banco", "-" + Money.plain(sm.deposits))
            // Deudas personales cobradas en la caja: dinero del dueño (no es venta ni del negocio).
            if (sm.ownerIn > 0) t.pair("Dinero del dueño (apartado)", Money.plain(sm.ownerIn))
            if (sm.ownerOut > 0) t.pair("Dinero del dueño sacado", "-" + Money.plain(sm.ownerOut))
            t.pair("Debe haber", Money.plain(sm.expected), Style.Bold)
            t.rule()
            if (bills.isNotEmpty()) {
                bills.filter { it.second > 0 }.forEach { (v, n) -> t.pair("   ${Money.plain(v)} x $n", Money.plain(v * n)) }
            }
            t.pair("Contado", Money.plain(counted), Style.Bold)
            val diff = counted - sm.expected
            t.pair(if (diff == 0L) "Cuadra" else if (diff > 0) "Sobrante" else "Faltante", Money.plain(kotlin.math.abs(diff)), Style.Bold)
            t.rule()
            t.pair("Tarjeta", Money.plain(sm.cardSales))
            t.pair("Transferencia", Money.plain(sm.transferSales))
            if (sm.creditSales > 0) t.pair("Ventas a crédito", Money.plain(sm.creditSales))
            if (notes.isNotBlank()) { t.rule(); t.left("Nota: $notes") }
            t.blank(); t.blank()
            t.center("______________________________".take(t.width - 4))
            t.center("Firma")
            return t
        }

        /**
         * La lista de los productos de la báscula para el vendedor: Tecla · Código · Producto · precio por libra, por
         * número. El nombre largo sigue debajo, en su columna; nada se corta. Sin tecla (número mayor de 112): "-".
         */
        fun forScaleList(s: AppSettings, items: List<com.vitrinapos.data.ScaleKeyboard.Item>, now: Long = Time.now()): Ticket {
            val t = of(s)
            t.title("PRODUCTOS DE LA BÁSCULA")
            t.center("${s.businessName.ifBlank { "Mi Tienda" }} · ${Time.date(now)}")
            t.rule()
            val unit = "${s.currencySymbol.ifBlank { "$" }}/lb"
            val keyW = 3
            val codeW = maxOf("Código".length, items.maxOfOrNull { it.code.length } ?: 0)
            val priceW = maxOf(unit.length, items.maxOfOrNull { Money.plain(it.price).length } ?: 0)
            val nameW = (t.width - keyW - codeW - priceW - 3).coerceAtLeast(6)
            fun row(k: String, c: String, n: String, p: String) = k.padEnd(keyW) + " " + c.padEnd(codeW) + " " + n.padEnd(nameW) + " " + p.padStart(priceW)
            t.raw(row("Tec", "Código", "Producto", unit), Style.Bold)
            for (it in items) {
                wrap(it.name, nameW).forEachIndexed { i, part ->
                    t.raw(if (i == 0) row(it.key?.toString() ?: "-", it.code, part, Money.plain(it.price)) else row("", "", part, ""))
                }
            }
            t.rule()
            t.center(when (items.size) { 0 -> "No hay productos con número"; 1 -> "1 producto"; else -> "${items.size} productos" })
            if (items.any { it.key == null }) t.center("Tecla \"-\": su número pasa de 112; se llama en la báscula por su código.")
            return t
        }

        /** Tarjeta de regalo: un paquete de sesiones que alguien le regaló al cliente. */
        /** Tarjeta de regalo de un lote, en la impresora de tickets: lo que regala, su QR y su código. */
        fun forGiftCard(s: AppSettings, g: com.vitrinapos.data.GiftCardInfo, branch: com.vitrinapos.db.Branch? = null): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.majorRule()
            t.title(g.batch.title.ifBlank { "Tarjeta de regalo" }.uppercase())
            t.blank()
            t.center(g.what(s.currencySymbol), Style.Bold)
            if (g.batch.kind == com.vitrinapos.data.GiftCards.AMOUNT && g.card.balance in 1 until g.batch.amount) t.center("Le quedan ${Money.format(g.card.balance, s.currencySymbol)}")
            g.batch.expiresAt?.takeIf { it > 0 }?.let { t.center("Válida hasta el ${Time.date(it)}") }
            t.blank()
            t.center("Para: ________________")
            t.center("De:   ________________")
            t.blank()
            t.qr(g.card.code)
            t.center(g.card.code, Style.Bold)
            t.majorRule()
            if (g.batch.message.isNotBlank()) t.center(g.batch.message)
            t.center("No se cambia por efectivo. Preséntela al usarla.")
            footer(t, s)
            return t
        }

        /**
         * Cambiar por otro producto (84): el vale de cambio en la impresora de tickets, con lo que vale, su código (y su código
         * de barras, que el lector lee en Vender), hasta cuándo vale y de qué venta salió.
         */
        fun forChangeVoucher(s: AppSettings, v: com.vitrinapos.data.ChangeVoucher, branch: com.vitrinapos.db.Branch? = null): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.majorRule()
            t.title("VALE DE CAMBIO")
            t.rule()
            t.pair("Valor", Money.format(v.balance, s.currencySymbol), Style.Bold)
            if (v.balance < v.amount) t.pair("Era de", Money.format(v.amount, s.currencySymbol))
            t.pair("Código", v.code, Style.Bold)
            t.pair("Vence", v.expiresAt?.let { Time.date(it) } ?: "No vence")
            t.rule()
            t.center("Por devolución de la ${v.originText}")
            if (v.items.isNotBlank()) t.center(v.items)
            t.blank()
            t.barcode(v.code)
            t.blank()
            t.center("Preséntelo en caja · si sobra, queda en el mismo vale")
            t.center("No se cambia por dinero")
            footer(t, s)
            return t
        }

        fun forGift(s: AppSettings, pack: com.vitrinapos.db.ClientPackage, recipient: String, branch: com.vitrinapos.db.Branch? = null): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.majorRule()
            t.title("TARJETA DE REGALO")
            t.blank()
            t.center("Para: $recipient", Style.Bold)
            if (pack.giftFrom.isNotBlank()) t.center("De parte de: ${pack.giftFrom}")
            t.blank()
            t.center(pack.name, Style.Bold)
            t.center(if (pack.sessions == 1L) "1 sesión" else "${pack.sessions} sesiones")
            pack.expiresAt?.takeIf { it > 0 }?.let { t.center("Válida hasta el ${Time.date(it)}") }
            t.blank()
            t.center("Código: R${pack.id.toString().padStart(6, '0')}", Style.Bold)
            t.majorRule()
            t.center("Llame o escríbanos para agendar su cita.")
            if (s.phone.isNotBlank()) t.center(s.phone)
            footer(t, s)
            return t
        }

        /** Comprobante de una sesión usada de un paquete (centro de masajes): usadas y disponibles. */
        fun forSession(
            s: AppSettings, use: com.vitrinapos.db.SessionUse, pack: com.vitrinapos.db.ClientPackage, clientName: String,
            branch: com.vitrinapos.db.Branch? = null,
        ): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.majorRule()
            t.title("COMPROBANTE DE SESIÓN")
            if (use.status == com.vitrinapos.data.SpaStatus.VOID) t.center("*** ANULADA ***", Style.Bold)
            t.pair(Time.date(use.createdAt), Time.time(use.createdAt))
            t.left("Cliente: $clientName")
            listOf(use.therapist.takeIf { it.isNotBlank() }?.let { "Terapeuta: $it" }, use.room.takeIf { it.isNotBlank() }).filterNotNull()
                .takeIf { it.isNotEmpty() }?.let { t.left(it.joinToString(" · ")) }
            t.rule()
            t.left(pack.name, Style.Bold)
            t.pair("Sesión de hoy", "${use.number} de ${pack.sessions}")
            if (use.note.isNotBlank()) t.left("Nota: ${use.note}")
            t.rule()
            // Como quedó al usar esta sesión (una reimpresión vieja no cambia).
            val left = (pack.sessions - use.number).coerceAtLeast(0)
            t.pair("SESIONES USADAS", use.number.toString(), Style.Bold)
            t.pair("SESIONES DISPONIBLES", left.toString(), Style.Bold)
            pack.expiresAt?.takeIf { it > 0 }?.let { t.pair("Paquete vence", Time.date(it)) }
            when (left) {
                0L -> t.center("Terminó su paquete. ¡Renuévelo en caja!")
                1L -> t.center("Le queda 1 sesión. Pregunte por la renovación.")
                else -> {}
            }
            t.majorRule()
            t.blank(); t.blank()
            t.center("______________________________".take(t.width - 4))
            t.center("Firma del cliente")
            footer(t, s)
            return t
        }

        /**
         * Recibo de un abono a ventas a crédito. [rows] son las filas del recibo (una por venta), [saleNumbers] el número de cada venta,
         * [balance] lo que el cliente queda debiendo y [previous] lo que debía antes (si se conoce).
         */
        fun forCreditPayment(
            s: AppSettings, rows: List<com.vitrinapos.db.CreditPayment>, clientName: String, saleNumbers: Map<Long, Long>,
            balance: Long, previous: Long? = null, branch: com.vitrinapos.db.Branch? = null,
        ): Ticket {
            val t = of(s)
            val first = rows.first()
            val voided = rows.all { it.status == com.vitrinapos.data.CreditStatus.VOID }
            header(t, s, branch = branch)
            t.rule()
            t.title("RECIBO DE ABONO")
            if (voided) t.center("*** ANULADO ***", Style.Bold)
            t.pair("Recibo #${first.number.toString().padStart(4, '0')}", Time.dateTime(first.createdAt))
            t.left("Cliente: $clientName")
            if (first.userName.isNotBlank()) t.left("Recibió: ${first.userName}")
            t.rule()
            rows.forEach { r -> t.pair("Venta #${(saleNumbers[r.saleId] ?: r.saleId).toString().padStart(4, '0')}", Money.plain(r.amount)) }
            t.rule()
            t.pair("ABONADO", Money.plain(rows.sumOf { it.amount }), Style.Bold)
            t.pair("Forma de pago", first.method)
            if (first.note.isNotBlank()) t.left("Nota: ${first.note}")
            t.rule()
            previous?.let { t.pair("Saldo anterior", Money.plain(it)) }
            t.pair(if (previous != null) "Saldo pendiente" else "Saldo pendiente hoy", Money.plain(balance), Style.Bold)
            if (balance == 0L) t.center("¡Cuenta saldada! Gracias")
            t.blank(); t.blank()
            t.center("______________________________".take(t.width - 4))
            t.center("Firma")
            footer(t, s)
            return t
        }

        /** Recibo de un abono a una deuda sin venta (no es factura: no lleva ITBIS ni comprobante fiscal). */
        fun forDebtPayment(s: AppSettings, p: com.vitrinapos.db.DebtPayment, d: com.vitrinapos.db.Debt, branch: com.vitrinapos.db.Branch? = null): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.rule()
            t.title("RECIBO DE ABONO")
            t.center("No es factura")
            if (p.status != com.vitrinapos.data.Banks.OK) t.center("*** ANULADO ***", Style.Bold)
            t.pair("Recibo #${p.number.toString().padStart(4, '0')}", Time.dateTime(p.createdAt))
            t.left("Cliente: ${d.clientName}")
            // Por qué le debe (la deuda de antes o la personal; lo escrito en "Otro" sale tal cual).
            if (d.reason.isNotBlank() && d.kind != com.vitrinapos.data.Debts.LOAN) t.left("Por: ${d.reason}")
            if (p.userName.isNotBlank()) t.left("Recibió: ${p.userName}")
            t.rule()
            t.pair("ABONADO", Money.plain(p.amount), Style.Bold)
            t.pair("Forma de pago", if (p.personal == 1L) com.vitrinapos.data.Debts.methodLabel(p.method) else p.method)
            if (p.note.isNotBlank()) t.left("Nota: ${p.note}")
            t.rule()
            t.pair("Saldo pendiente hoy", Money.plain(d.balance), Style.Bold)
            if (d.balance == 0L) t.center("¡Deuda saldada! Gracias")
            t.blank(); t.blank()
            t.center("______________________________".take(t.width - 4))
            t.center("Firma")
            footer(t, s)
            return t
        }

        /**
         * Comprobante de recepción del taller. [statusLink]: el enlace de la orden (negocio en la nube con la consulta en
         * línea encendida): va en el QR para que el cliente vea cómo va su equipo con la cámara. Sin enlace, el QR lleva
         * solo el código (REP-0042) para abrir la orden con el lector. El personal puede escanear cualquiera de los dos.
         */
        fun forRepair(s: AppSettings, r: com.vitrinapos.db.RepairOrder, branch: com.vitrinapos.db.Branch? = null, statusLink: String? = null): Ticket {
            val t = of(s)
            val sym = s.currencySymbol
            header(t, s, branch = branch)
            t.rule()
            t.title("COMPROBANTE DE RECEPCIÓN")
            t.center(com.vitrinapos.data.repairCode(r.number), Style.Big)
            t.rule()
            t.pair("Fecha", Time.dateTime(r.createdAt))
            t.left("Cliente: ${r.clientName}")
            if (r.clientPhone.isNotBlank()) t.left("Tel.: ${com.vitrinapos.data.Phones.display(r.clientPhone, s.whatsappCountry)}")
            t.left("Equipo: ${com.vitrinapos.data.DeviceTypes.label(r.deviceType)} ${listOf(r.brand, r.model).filter { it.isNotBlank() }.joinToString(" ")}".trim())
            if (r.serial.isNotBlank()) t.left("${if (r.deviceType == com.vitrinapos.data.DeviceTypes.PHONE) "IMEI" else "Serie"}: ${r.serial}")
            if (r.color.isNotBlank()) t.left("Color: ${r.color}")
            if (r.problem.isNotBlank()) t.left("Falla: ${r.problem}")
            repairConditionLines(r.conditionText, r.accessories).forEach { t.left(it) }
            t.rule()
            if (r.estimate > 0) t.pair("Presupuesto", Money.format(r.estimate, sym))
            if (r.diagnosisFee > 0) t.pair("Diagnóstico", Money.format(r.diagnosisFee, sym))
            if (r.deposit > 0) t.pair("Abono", Money.format(r.deposit, sym))
            if (r.estimate > 0 && r.deposit > 0) t.pair("Saldo estimado", Money.format(com.vitrinapos.data.repairBalance(r.estimate, r.deposit), sym), Style.Bold)
            r.estimatedAt?.let { t.pair("Entrega estimada", Time.date(it)) }
            if (r.technician.isNotBlank()) t.pair("Técnico", r.technician)
            if (r.receivedBy.isNotBlank()) t.pair("Recibió", r.receivedBy)
            t.rule()
            if (statusLink != null) {
                t.qr(statusLink)
                t.center("Escanea para ver cómo va tu equipo")
                t.blank()
            } else t.qr(com.vitrinapos.data.repairCode(r.number))
            if (s.repairTerms.isNotBlank()) t.center(s.repairTerms)
            if (r.diagnosisFee > 0) t.center("Si no aprueba la reparación, se cobra el diagnóstico.")
            // Con los días de abandonado en 0 (apagado) no se dice nada.
            if (s.repairAbandonDays > 0) t.center("Equipos no retirados en ${s.repairAbandonDays} días se consideran abandonados.")
            t.blank(); t.blank()
            t.center("______________________________".take(t.width - 4))
            t.center("Firma del cliente")
            footer(t, s)
            return t
        }

        /**
         * Ticket del turno del lavadero: el número grande, cuántos hay delante, el vehículo, los servicios
         * y el código de barras que se escanea al recoger el vehículo.
         */
        fun forWash(
            s: AppSettings, w: com.vitrinapos.db.WashTicket, ahead: Int = 0, waitMin: Int = 0, branch: com.vitrinapos.db.Branch? = null,
            liveUrl: String? = null, stampLine: String? = null,
        ): Ticket {
            val t = of(s)
            val sym = s.currencySymbol
            header(t, s, branch = branch)
            t.rule()
            t.center("SU TURNO")
            t.center(com.vitrinapos.data.Washes.turn(w.number), Style.Big)
            if (ahead > 0) t.center("$ahead ${if (ahead == 1) "vehículo" else "vehículos"} delante" + (if (waitMin > 0) " · aprox. $waitMin min" else ""))
            else if (w.status == com.vitrinapos.data.WashStatus.QUEUE) t.center("¡Es el siguiente!")
            t.rule()
            t.pair("Fecha", Time.dateTime(w.createdAt))
            if (w.plate.isNotBlank()) t.pair("Placa", w.plate, Style.Bold)
            val vehicle = listOf(com.vitrinapos.data.VehicleType.of(w.vehicleType).label, w.model, w.color.lowercase()).filter { it.isNotBlank() }.joinToString(" ")
            t.kv("Vehículo", vehicle)
            if (w.clientName.isNotBlank()) t.kv("Cliente", w.clientName)
            t.rule()
            com.vitrinapos.data.WashItems.parse(w.items).forEach { i ->
                t.pair(if (i.qty != 1.0) "${i.qty.fmtQty()} x ${i.name}" else i.name, Money.plain(Math.round(i.price * i.qty)))
            }
            t.pair("TOTAL", Money.format(w.total, sym), Style.Bold)
            if (w.saleId != null) t.center("PAGADO")
            if (w.reward == 1L) t.center("¡Lavado gratis por sus sellos!", Style.Bold)
            else if (stampLine != null) t.center(stampLine)
            t.rule()
            t.barcode(w.code)
            t.center("Presente este ticket al recoger su vehículo.")
            // Seguimiento en vivo: el cliente escanea el QR con su celular y ve en qué etapa va.
            if (liveUrl != null && w.status in com.vitrinapos.data.WashStatus.open) {
                t.blank(); t.qr(liveUrl); t.center("Escanee para ver en vivo")
                t.center("cuándo está listo su vehículo.")
            }
            if (w.phone.isNotBlank()) t.center("Le avisamos por WhatsApp cuando esté listo.")
            footer(t, s)
            return t
        }

        /**
         * Vender y cobrar en caja: el papelito del pedido. El cliente lo lleva a la caja; el código de barras es el número
         * y el QR lleva el pedido entero (la caja lo crea aunque el equipo del vendedor no tenga internet).
         */
        fun forOrder(s: AppSettings, o: com.vitrinapos.db.SaleOrder, qr: String?, branch: com.vitrinapos.db.Branch? = null): Ticket {
            val t = of(s)
            val sym = s.currencySymbol
            t.center(s.businessName.ifBlank { "Mi Tienda" }, Style.Bold)
            if (branch != null && branch.id != com.vitrinapos.data.MAIN_BRANCH) t.center(branch.name)
            t.center("PEDIDO · PAGUE EN CAJA")
            t.center(o.number, Style.Big)
            // El nombre para llamarlo, grande debajo del número: el cliente dice en la caja los dos.
            val name = com.vitrinapos.data.Orders.callName(o)
            if (name.isNotBlank()) t.center(name, Style.Big)
            t.rule()
            if (o.clientName.isNotBlank() && o.clientName != com.vitrinapos.data.Orders.WALK_IN && o.clientName != name) t.kv("Cliente", o.clientName)
            com.vitrinapos.data.Orders.items(o).forEach { l ->
                t.left(l.name)
                t.pair("${l.qty.fmtQty()} x ${Money.plain(l.price)}", Money.plain(Math.round(l.qty * l.price)))
            }
            t.rule()
            t.pair("TOTAL", Money.format(o.total, sym), Style.Bold)
            t.rule()
            t.left("Vendedor: ${o.sellerName.ifBlank { "-" }} · ${Time.time(o.createdAt)}")
            o.expiresAt?.let { t.left("Vence: ${Time.time(it)}" + if (Time.startOfDay(it) != Time.startOfDay(o.createdAt)) " del ${Time.date(it)}" else "") }
            if (o.note.isNotBlank()) t.left("Nota: ${o.note}")
            t.barcode(com.vitrinapos.data.Orders.barcode(o.number))
            if (qr != null) { t.qr(qr); t.center("Sin internet, la caja escanea este código") }
            t.center("Este papel NO es factura.")
            t.center("Su factura se la da la caja.")
            return t
        }

        /** Pago de un lavador: sus lavados del período, la comisión, las propinas y el total (con línea para firmar). */
        fun forWasherPay(s: AppSettings, w: com.vitrinapos.data.WasherPay, period: String): Ticket {
            val t = of(s)
            val sym = s.currencySymbol
            header(t, s)
            t.rule()
            t.title("PAGO DE LAVADOR")
            t.center(w.name, Style.Big)
            t.center(period)
            t.rule()
            w.tickets.forEach { x ->
                t.pair("${com.vitrinapos.data.Washes.turn(x.number)} ${x.plate}".trim(), Money.plain(x.total))
                if (x.tip > 0) t.pair("   Propina", Money.plain(x.tip))
            }
            t.rule()
            t.pair("Lavados", w.washes.toString())
            t.pair("Servicios", Money.format(w.services, sym))
            t.pair("Comisión", Money.format(w.commission, sym))
            t.pair("Propinas", Money.format(w.tips, sym))
            t.pair("TOTAL A PAGAR", Money.format(w.toPay, sym), Style.Bold)
            if (w.avgMinutes > 0) t.pair("Tiempo promedio", "${w.avgMinutes} min")
            t.blank(); t.blank()
            t.center("______________________________".take(t.width - 4))
            t.center("Recibido por ${w.name}")
            footer(t, s)
            return t
        }

        /** Cartel para el mostrador: "Reserva desde tu celular" con el QR de la página de reservas. */
        /** Carnet del socio del lavadero, impreso: su plan, su placa y el QR que se escanea al llegar. */
        fun forMemberCard(s: AppSettings, m: com.vitrinapos.db.WashMember, code: String, qr: String): Ticket {
            val t = of(s)
            header(t, s)
            t.rule()
            t.center("CARNET DE SOCIO", Style.Bold)
            t.center(m.clientName, Style.Big)
            t.center(m.planName + if (m.washes > 0) " · ${m.washes} lavados" else " · ilimitado")
            t.center(com.vitrinapos.data.WashMembers.platesOf(m).joinToString(" · "), Style.Bold)
            t.blank()
            t.qr(qr)
            t.center(code, Style.Bold)
            t.center((if (m.monthly == 1L) "Renueva el " else "Vence el ") + com.vitrinapos.data.Time.date(m.paidUntil))
            t.blank()
            t.center("Muéstralo al llegar: el turno se")
            t.center("abre con tu placa y tu plan.")
            return t
        }

        /** [kind]: la página del cartel; arriba sale su "nombre en la página" (vacío = el del negocio). */
        fun forBookingPoster(s: AppSettings, url: String, what: String, kind: String): Ticket {
            val t = of(s)
            header(t, s, name = com.vitrinapos.data.Bookings.pageName(s, kind))
            t.rule()
            t.center("RESERVA DESDE TU CELULAR", Style.Bold)
            t.center(what)
            t.blank()
            t.qr(url)
            t.blank()
            t.center("Escanea el código con la cámara,")
            t.center("elige el día y la hora, y listo.")
            t.blank()
            t.center(url.removePrefix("https://"))
            footer(t, s)
            return t
        }

        /** Ticket de prueba: la venta de muestra del diseño elegido, con "TICKET DE PRUEBA", el diseño, el papel y los acentos. */
        fun test(s: AppSettings): Ticket = sample(s, sample = true)

        /**
         * Prueba de la impresora (Configuración → Impresora → Imprimir prueba): corta, con el nombre del negocio,
         * por dónde está conectada ([where], por ejemplo "Red · 192.168.1.50:9100") y el aviso de que quedó lista.
         */
        fun connectionTest(s: AppSettings, where: String): Ticket {
            val t = of(s)
            t.center(s.businessName.ifBlank { "Mi Tienda" }, Style.Big)
            t.blank()
            t.title("PRUEBA DE IMPRESORA")
            t.blank()
            t.left("Conectada por: $where")
            t.left("Papel: ${s.paperWidthMm} mm (${s.ticketChars} letras por línea)")
            t.left("Acentos: á é í ó ú ñ Ñ ¿? ¡!")
            t.rule()
            t.center("Si lees esto, la impresora quedó lista.", Style.Bold)
            return t
        }

        /** Encabezado: logo, nombre en letra grande y los datos del negocio. Con [branch], los de esa sucursal. [name]: otro nombre arriba (el de una página de reservas). */
        private fun header(t: Ticket, s: AppSettings, fiscal: Boolean = false, branch: com.vitrinapos.db.Branch? = null, sale: Boolean = false, name: String = s.businessName) {
            if (s.ticketLogo && !s.logoPath.isNullOrBlank()) t.logo()
            // Compacto: en el ticket de venta solo el nombre (y la sucursal), en negrita. Un comprobante fiscal y los demás
            // (recepción del taller, corte…) llevan siempre todos los datos.
            val short = t.design == Design.COMPACT && sale && !fiscal
            // Ultraligero: el nombre en negrita del tamaño normal (sin letra grande, que gasta más).
            t.center(name.ifBlank { "Mi Tienda" }, if (short || t.design == Design.LIGHT) Style.Bold else Style.Big)
            if (branch != null && branch.id != com.vitrinapos.data.MAIN_BRANCH) t.center(branch.name, Style.Bold)
            if (short) return
            if (s.businessTagline.isNotBlank()) {
                // Elegante: el eslogan entre rayitas ("— Tu solución tecnológica —").
                val tag = s.businessTagline.trim()
                if (t.design == Design.ELEGANT && tag.length + 4 <= t.width) t.center("— $tag —") else t.center(tag)
            }
            // En un comprobante fiscal van la razón social y el RNC o la cédula del emisor.
            if (fiscal && s.fiscalName.isNotBlank() && s.fiscalName != s.businessName) t.center(s.fiscalName, Style.Bold)
            val address = if (fiscal) s.fiscalAddress.ifBlank { s.address } else branch?.address?.takeIf { it.isNotBlank() } ?: s.address
            if (address.isNotBlank()) t.center(address)
            val id = if (fiscal) s.fiscalRnc.ifBlank { s.taxId } else s.taxId
            val idLabel = if (com.vitrinapos.fiscal.TaxId.digits(id).length == 11) "Cédula" else "RNC"
            val phone = branch?.phone?.takeIf { it.isNotBlank() } ?: s.phone
            val contact = listOfNotNull(phone.takeIf { it.isNotBlank() }?.let { "Tel. $it" }, id.takeIf { it.isNotBlank() }?.let { "$idLabel $it" })
            // Si no caben juntos en una línea, cada uno en la suya (en 58 mm).
            if (contact.isNotEmpty()) {
                val joined = contact.joinToString("  ·  ")
                if (joined.length <= t.width) t.center(joined) else contact.forEach { t.center(it) }
            }
        }

        /** Encabezado del e-CF: tipo de comprobante, e-NCF y comprador. */
        private fun fiscalHead(t: Ticket, d: com.vitrinapos.db.EcfDoc) {
            val type = com.vitrinapos.fiscal.EcfType.of(d.type.toInt())
            if (t.design == Design.MODERN) {
                t.band(type.title.uppercase())
                t.center("e-NCF  ${d.encf}", Style.Bold)
            } else {
                t.center(type.title.uppercase(), Style.Bold)
                t.center("e-NCF ${d.encf}", Style.Bold)
            }
            xmlValue(d.xml, "FechaVencimientoSecuencia")?.let { t.pair("Vence secuencia", it) }
            if (d.buyerRnc.isNotBlank()) {
                t.left("${if (d.buyerRnc.length == 11) "Cédula" else "RNC"} comprador: ${d.buyerRnc}")
                if (d.buyerName.isNotBlank()) t.left(d.buyerName)
            }
            if (d.refEncf.isNotBlank()) t.left("Modifica: ${d.refEncf}")
            if (t.design == Design.MODERN) t.blank() else t.rule()
        }

        /** Pie del e-CF: QR de consulta, código de seguridad y fecha de firma (Informe Técnico, 18.2.3). */
        private fun fiscalFoot(t: Ticket, s: AppSettings, d: com.vitrinapos.db.EcfDoc) {
            if (t.design == Design.MODERN) { t.blank(); t.band("COMPROBANTE FISCAL") }
            t.blank()
            val issued = com.vitrinapos.fiscal.EcfIssued(d.type.toInt(), d.encf, "", d.securityCode, d.signedAt, d.total, d.buyerRnc)
            t.qr(com.vitrinapos.fiscal.Ecf.qrUrl(com.vitrinapos.fiscal.DgiiEnv.of(d.env.ifBlank { s.fiscalEnv }), com.vitrinapos.fiscal.TaxId.digits(s.fiscalRnc), issued, d.signedAt))
            t.center("Código de seguridad: ${d.securityCode}")
            t.center("Fecha de firma: ${com.vitrinapos.fiscal.Ecf.stamp(d.signedAt)}")
            if (d.env.isNotBlank() && d.env != "PROD") t.center("*** AMBIENTE DE ${com.vitrinapos.fiscal.DgiiEnv.of(d.env).title.uppercase()}: SIN VALIDEZ FISCAL ***")
        }

        private fun xmlValue(xml: String, tag: String): String? =
            Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)

        /**
         * Totales del ticket. Con [byRate] (venta con más de una tasa) sale el ITBIS de cada tasa con su letra
         * ("ITBIS 18% (G)", "ITBIS 16% (R)") y lo exento; si no, una sola línea de ITBIS a la tasa [rate] (la del negocio si es null).
         */
        private fun totals(
            t: Ticket, s: AppSettings, gross: Long, discount: Long, tax: Long, total: Long, included: Boolean,
            byRate: Map<Double, Long>? = null, exempt: Long = 0, rate: Double? = null, label: String = PAID, mixed: Boolean = byRate != null,
        ): Unit {
            val taxLabel = "${s.taxName} ${(rate ?: s.taxRate).fmtQty()}%" + if (included) " incl." else ""
            val rateLines = byRate?.entries?.sortedByDescending { it.key }?.filter { it.value != 0L }
                ?.map { (r, v) -> "${s.taxName} ${r.fmtQty()}% (${com.vitrinapos.data.Itbis.letter(r)})" to Money.plain(v) }
            val exemptText = if (byRate != null && exempt > 0) "(exento E: ${Money.plain(exempt)})" else null
            // Con varias tasas y el ITBIS incluido: el subtotal va sin ITBIS para que subtotal + ITBIS = total (como en la maqueta).
            val base = if (rateLines != null && included) total - tax else null
            val sub = if (base != null && discount == 0L) base else gross
            if (t.design == Design.MODERN) {
                t.pair("Subtotal", Money.plain(sub))
                if (discount > 0) t.pair("Descuento", "-" + Money.plain(discount))
                if (base != null && discount > 0) t.pair("Sin ITBIS", Money.plain(base))
                if (rateLines != null) { rateLines.forEach { (a, b) -> t.pair(a, b) }; exemptText?.let { t.left(it) } }
                else if (tax > 0) t.pair(taxLabel, Money.plain(tax))
                t.blank()
                t.center(label, Style.Bold)
                val amount = Money.format(total, s.currencySymbol)
                if (amount.length <= t.width / 2) t.center(amount, Style.Big) else t.center(amount, Style.Bold)
                t.blank()
                return
            }
            val sym = s.currencySymbol
            val amount = Money.format(total, sym)
            val d = t.design
            // Los diseños nuevos: el total en letra de doble alto (sin franja negra). Si "TOTAL PAGADO" y el importe no caben
            // juntos, solo "TOTAL".
            fun tallTotal() = t.pair(if (label.length + 1 + amount.length <= t.width) label else "TOTAL", amount, Style.Tall)
            if (d == Design.DETAILED) {
                // Detallado: el subtotal sin ITBIS, el ITBIS de cada tasa (lo que suma su columna) y lo exento.
                if (discount > 0) { t.pair("Subtotal", Money.plain(gross)); t.pair("Descuento", "-" + Money.plain(discount)) }
                t.pair("Subtotal sin ${s.taxName}", Money.plain(total - tax))
                // Lo exento ya va dentro del subtotal: se dice cuánto es, con sangría (no se suma).
                if (exempt > 0) t.pair("  Incluye exento" + if (mixed) " (E)" else "", Money.plain(exempt))
                byRate.orEmpty().entries.sortedByDescending { it.key }.filter { it.value != 0L }.forEach { (r, v) ->
                    t.pair("${s.taxName} ${r.fmtQty()}%" + (if (mixed) " (${com.vitrinapos.data.Itbis.letter(r)})" else ""), Money.plain(v))
                }
                t.pair("Total ${s.taxName}", Money.plain(tax), Style.Bold)
                t.separator('=')
                tallTotal()
                return
            }
            // Ordenado, Total en recuadro y Factura: los importes con sangría, alineados a la derecha.
            if (d == Design.CLASSIC || d == Design.BOXED || d == Design.INVOICE) {
                val ind = if (t.width >= 48) 18 else 8
                // Con un importe grande la sangría se achica para que la etiqueta y el importe quepan en la línea.
                fun right(a: String, b: String) {
                    val room = (t.width - a.length - b.length - 1).coerceAtMost(ind)
                    if (room >= 0) t.raw(" ".repeat(room) + a.padEnd(t.width - room - b.length) + b) else t.pair(a, b)
                }
                right("Subtotal", Money.plain(sub))
                if (discount > 0) right("Descuento", "-" + Money.plain(discount))
                if (base != null && discount > 0) right("Sin ITBIS", Money.plain(base))
                if (rateLines != null) { rateLines.forEach { (a, b) -> right(a, b) }; exemptText?.let { t.indented(ind, it) } }
                else if (tax > 0) right(taxLabel, Money.plain(tax))
                when (d) {
                    Design.BOXED -> boxedTotal(t, amount, label)
                    // Factura: una raya doble debajo de los importes y el total de doble alto, también con sangría.
                    Design.INVOICE -> {
                        val name = if (label.length + 1 + amount.length <= t.width) label else "TOTAL"
                        val room = (t.width - name.length - amount.length - 1).coerceAtMost(ind)
                        t.raw(" ".repeat(ind) + "=".repeat(t.width - ind))
                        if (room >= 0) t.raw(" ".repeat(room) + name.padEnd(t.width - room - amount.length) + amount, Style.Tall) else t.pair(name, amount, Style.Tall)
                    }
                    else -> totalBand(t, total, sym, label)
                }
                return
            }
            // Supermercado: las etiquetas en mayúsculas ("SUBTOTAL", "ITBIS 18% INCL.").
            fun cap(x: String) = if (d == Design.MARKET) x.uppercase() else x
            // Los demás: cada importe a la derecha de su nombre.
            if (d == Design.SAVINGS) {
                // Con ahorro y ITBIS: el subtotal sin ITBIS y el ITBIS de cada tasa, aunque el precio ya lo incluya.
                if (discount > 0) { t.pair("Subtotal", Money.plain(gross)); t.pair("Descuento", "-" + Money.plain(discount)) }
                if (tax > 0 || rateLines != null) t.pair("Subtotal sin ${s.taxName}", Money.plain(total - tax))
                else if (discount == 0L) t.pair("Subtotal", Money.plain(sub))
                if (rateLines != null) { rateLines.forEach { (a, b) -> t.pair(a, b) }; exemptText?.let { t.left(it) } }
                else if (tax > 0) t.pair("${s.taxName} ${(rate ?: s.taxRate).fmtQty()} %", Money.plain(tax))
            } else {
                // Compacto: el subtotal solo si no es igual al total.
                if (d != Design.COMPACT || sub != total) t.pair(cap("Subtotal"), Money.plain(sub))
                if (discount > 0) t.pair(cap("Descuento"), "-" + Money.plain(discount))
                if (base != null && discount > 0) t.pair(cap("Sin ITBIS"), Money.plain(base))
                if (rateLines != null) { rateLines.forEach { (a, b) -> t.pair(cap(a), b) }; exemptText?.let { t.left(cap(it)) } }
                else if (tax > 0) t.pair(cap(taxLabel), Money.plain(tax))
            }
            when (d) {
                // Clásico: "TOTAL RD$ ........ 915.00" en una línea.
                Design.DASHED -> t.pair("TOTAL ${sym.trim()}".trim(), Money.plain(total), Style.Bold)
                // Elegante: entre líneas dobles, centrado.
                Design.ELEGANT -> { t.majorRule(); t.center("TOTAL $amount", Style.Bold) }
                // Letra grande: el total al doble (si no cabe, de doble alto).
                Design.LARGE -> t.pair("TOTAL", amount, if ("TOTAL".length + amount.length + 1 <= t.width / 2) Style.Big else Style.Tall)
                Design.MINIMAL -> { t.gap(); t.pair("Total", amount, Style.Bold) }
                // Punteado: "TOTAL PAGADO ...... RD$915.00" de doble alto.
                Design.DOTTED -> tallTotal()
                // Supermercado: entre asteriscos.
                Design.MARKET -> { t.majorRule(); tallTotal() }
                // Ultraligero: un espacio y el total de doble alto (lo único más grande del ticket).
                Design.LIGHT -> { t.gap(); tallTotal() }
                else -> t.pair("TOTAL", amount, Style.Bold)
            }
        }

        /**
         * Ordenado: el total en una franja negra, con un espacio a cada lado (la palabra no toca el borde izquierdo ni el
         * último número el derecho) y al menos dos espacios entre la palabra y el importe. En letra grande si cabe; si no,
         * en 58 mm [label] ("TOTAL PAGADO" o "TOTAL A PAGAR") en una franja y el importe debajo (grande si cabe, si no en negrita normal); en 80 mm,
         * en una franja de negrita normal.
         */
        internal fun totalBand(t: Ticket, total: Long, sym: String, label: String = PAID) {
            val amount = Money.format(total, sym)
            fun band(left: String, right: String, style: Style): Boolean {
                val w = t.cols(style)
                val gap = w - 2 - left.length - right.length
                if (gap < 2) return false
                t.lines += Line(" $left" + " ".repeat(gap) + "$right ", style, inverse = true)
                return true
            }
            if (band("TOTAL", amount, Style.Big)) return
            if (t.width < 48) {
                // 58 mm: el título en una franja y el importe debajo, también en negro.
                if (!band(label, sym.trim(), Style.Bold)) band("TOTAL", sym.trim(), Style.Bold)
                val plain = Money.plain(total)
                val style = if (plain.length + 2 <= t.width / 2) Style.Big else Style.Bold
                if (plain.length + 2 <= t.cols(style)) { t.lines += Line("$plain ", style, Align.Right, inverse = true); return }
                t.lines += Line(" $plain".take(t.width), Style.Bold, inverse = true)
                return
            }
            if (band("TOTAL", amount, Style.Bold)) return
            t.pair(" TOTAL", "$amount ", Style.Bold, inverse = true)
        }

        /**
         * Total en recuadro: "TOTAL PAGADO ... RD$915.00" en negrita, dentro de un cuadro (o +---+ sin acentos). [label]:
         * "TOTAL PAGADO" (la venta ya se cobró), "TOTAL A PAGAR" (queda algo pendiente) o "TOTAL"; si no cabe, "TOTAL".
         */
        internal fun boxedTotal(t: Ticket, amount: String, label: String = PAID) {
            val inner = t.width - 4
            t.box(listOf((if (label.length + 2 + amount.length <= inner) label else "TOTAL") to amount), Style.Bold)
        }

        private fun footer(t: Ticket, s: AppSettings) {
            t.blank()
            if (s.ticketFooter.isBlank()) return
            // La primera línea del mensaje en negrita ("¡Gracias por su compra!"), el resto normal.
            val parts = s.ticketFooter.trim().split('\n')
            t.center(parts.first(), Style.Bold)
            parts.drop(1).filter { it.isNotBlank() }.forEach { t.center(it) }
        }
    }
}
