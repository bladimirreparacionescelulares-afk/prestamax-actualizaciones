package com.vitrinapos.print

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Money
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Time
import com.vitrinapos.data.fmtQty
import com.vitrinapos.db.Sale
import com.vitrinapos.db.SaleItem
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.text.Normalizer

/**
 * Un ticket como lista de líneas con formato. Sirve para imprimir (ESC/POS)
 * y para mostrar la vista previa en pantalla con el mismo contenido.
 */
class Ticket(val width: Int, val design: Design = Design.CLASSIC) {
    enum class Style { Normal, Bold, Big }
    enum class Align { Left, Center, Right }

    /** Diseños del ticket (2.6): "Ordenado" (columnas) y "Moderno" (franjas negras por sección). */
    enum class Design(val title: String, val detail: String) {
        CLASSIC("Ordenado", "Columnas alineadas y el total en una franja negra"),
        MODERN("Moderno", "Secciones con franjas negras y el total centrado");

        companion object {
            fun of(key: String) = entries.firstOrNull { it.name == key } ?: CLASSIC
        }
    }

    /**
     * Una línea del ticket. [inverse]: letras blancas sobre fondo negro (franja). [logo]: aquí va el logo del negocio.
     * [qr] y [barcode]: códigos que dibuja la propia impresora.
     */
    data class Line(
        val text: String, val style: Style = Style.Normal, val align: Align = Align.Left, val qr: String? = null,
        val inverse: Boolean = false, val barcode: String? = null, val logo: Boolean = false,
    )

    val lines = mutableListOf<Line>()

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

    /** Franja negra de lado a lado con el texto en blanco. Un título largo sigue en otra franja debajo. */
    fun band(text: String, align: Align = Align.Center, style: Style = Style.Bold) {
        val w = cols(style)
        if (align == Align.Left) wrap(text, w - 1).forEach { lines += Line(" $it", style, align, inverse = true) }
        else wrap(text, w).forEach { lines += Line(it.trim(), style, align, inverse = true) }
    }

    /** Título de una sección: en negrita centrado (Ordenado) o en una franja negra (Moderno). */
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
        fun line(a: String, b: String) = Line(a + " ".repeat((w - a.length - b.length).coerceAtLeast(1)) + b, style, inverse = inverse)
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

    /** Bytes ESC/POS para impresoras térmicas compatibles con Epson. [logo]: el logo ya en puntos (o null para no imprimirlo). */
    fun escPos(ascii: Boolean, openDrawer: Boolean, cut: Boolean = true, logo: MonoBitmap? = null): ByteArray {
        val out = ByteArrayOutputStream()
        val cp850 = if (ascii) null else runCatching { Charset.forName("IBM850") }.getOrNull()
        fun cmd(vararg b: Int) = b.forEach { out.write(it) }
        cmd(0x1B, 0x40) // inicializar
        if (cp850 != null) cmd(0x1B, 0x74, 2) // tabla de caracteres PC850 (acentos y ñ)
        for (line in lines) {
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
            }
            // La franja negra se imprime en blanco sobre negro y ocupa todo el ancho (alineada a la izquierda, ya con espacios).
            val body = if (line.inverse) { cmd(0x1B, 0x61, 0); cmd(0x1D, 0x42, 1); aligned(line) } else line.text
            val text = if (cp850 != null) printable(body, cp850) else stripAccents(printable(body))
            out.write(text.toByteArray(cp850 ?: Charsets.US_ASCII))
            if (line.inverse) cmd(0x1D, 0x42, 0)
            out.write(0x0A)
        }
        cmd(0x1B, 0x45, 0); cmd(0x1D, 0x21, 0x00); cmd(0x1B, 0x61, 0)
        cmd(0x1B, 0x64, 4) // avanzar papel
        if (cut) cmd(0x1D, 0x56, 0x42, 0x00) // corte parcial
        if (openDrawer) cmd(0x1B, 0x70, 0x00, 0x19, 0xFA)
        return out.toByteArray()
    }

    companion object {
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
        fun of(s: AppSettings) = Ticket(s.ticketChars, Design.of(s.ticketDesign))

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
        ): Ticket {
            val t = of(s)
            val modern = t.design == Design.MODERN
            val narrow = t.width < 48
            header(t, s, fiscal = ecf != null, branch = branch)
            if (area.isNotBlank()) t.center("— $area —", Style.Bold)
            if (modern) t.blank() else t.separator('=')
            if (ecf != null) fiscalHead(t, ecf)
            else if (modern) { t.band("TICKET DE VENTA"); t.blank() }
            if (repair != null) {
                t.title("COMPROBANTE DE ENTREGA")
                t.center(com.vitrinapos.data.repairCode(repair.number), Style.Big)
                t.left("Equipo: ${com.vitrinapos.data.DeviceTypes.label(repair.deviceType)} ${listOf(repair.brand, repair.model).filter { it.isNotBlank() }.joinToString(" ")}".trim())
                if (repair.serial.isNotBlank()) t.left("${if (repair.deviceType == com.vitrinapos.data.DeviceTypes.PHONE) "IMEI" else "Serie"}: ${repair.serial}")
                t.left("Recibido: ${Time.date(repair.createdAt)}")
                if (modern) t.blank() else t.separator()
            }
            // Datos de la venta.
            val number = if (sale.number < 0) "P${-sale.number}" else "#" + sale.number.toString().padStart(4, '0')
            val client = ecf?.buyerName?.ifBlank { null } ?: sale.clientName
            val seller = sale.userName.ifBlank { s.sellerName }
            if (modern) {
                t.kv("Venta", number); t.kv("Fecha", Time.dateTime(sale.createdAt)); t.kv("Cliente", client)
                if (seller.isNotBlank()) t.kv("Atendió", seller)
            } else {
                val head = "Venta $number"
                val date = Time.dateTime(sale.createdAt)
                if (head.length + date.length + 1 <= t.width) t.pair(head, date) else { t.pair(head, Time.date(sale.createdAt)); t.pair("Hora", Time.time(sale.createdAt)) }
                t.left("Cliente: $client")
                if (seller.isNotBlank()) t.left("Atendió: $seller")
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
            fun itemName(it: SaleItem) = if (markExempt && it.taxable == 0L) "${it.name} (E)" else it.name
            // Venta por peso: la cantidad con sus 3 decimales y la unidad.
            fun weightUnit(it: SaleItem) = it.productId?.let { id -> units[id] }?.takeIf { u -> com.vitrinapos.data.Scale.isWeight(u) && it.packQty == 1.0 }
            fun byWeight(it: SaleItem) = weightUnit(it)?.let { u -> "${com.vitrinapos.data.Scale.fmt3(it.qty)} $u x ${Money.plain(it.price)}/$u" }
            if (modern) { t.blank(); t.band("ARTÍCULOS", Align.Left) } else t.separator()
            // 80 mm: columnas CANT · DESCRIPCIÓN · IMPORTE. Las columnas se ensanchan si una cantidad (1.255 lb) o un importe
            // grande no caben, para no cortar ningún número.
            fun amountOf(it: SaleItem) = Money.plain(Math.round(it.qty * it.price)) + mark(it)
            // Ofertas: debajo de cada artículo en oferta, el precio de antes ("Antes 200.00 · oferta").
            fun before(it: SaleItem) = if (it.listPrice > it.price && it.price > 0) "Antes ${Money.plain(it.listPrice)} · oferta" else null
            // Servicios con precio y costo al vender: el detalle debajo ("Samsung A15 · IMEI …4567"; el IMEI con sus 4 últimos).
            fun detailOf(it: SaleItem) = com.vitrinapos.data.SaleDetail.mask(it.detail).ifBlank { null }
            val qtyW = (items.maxOfOrNull { it.qty.fmtQty().length } ?: 0).coerceAtLeast(4)
            val amountW = (items.maxOfOrNull { amountOf(it).length } ?: 0).coerceAtLeast(if (mixed) 14 else 12)
            val nameW = t.width - qtyW - 2 - amountW
            if (!modern && !narrow && nameW >= 14) {
                // Debajo de cada artículo, el código y el precio de cada uno.
                t.pair("CANT".padEnd(qtyW + 1) + "DESCRIPCIÓN", "IMPORTE" + (if (mixed) "  " else ""), Style.Bold)
                val pad = " ".repeat(qtyW + 2)
                items.forEach {
                    val names = wrap(itemName(it), nameW)
                    t.raw(it.qty.fmtQty().padStart(qtyW) + "  " + names.first().padEnd(nameW) + amountOf(it).padStart(amountW))
                    names.drop(1).forEach { n -> t.raw(pad + n) }
                    val detail = listOfNotNull(it.code.takeIf { c -> c.isNotBlank() }, byWeight(it) ?: "${Money.plain(it.price)} c/u".takeIf { _ -> it.qty != 1.0 || it.code.isNotBlank() })
                    if (detail.isNotEmpty()) t.indented(qtyW + 2, detail.joinToString(" · "))
                    before(it)?.let { b -> t.indented(qtyW + 2, b) }
                    detailOf(it)?.let { d -> t.indented(qtyW + 2, d) }
                    it.serials.split(',').filter { sn -> sn.isNotBlank() }.forEach { sn -> t.indented(qtyW + 2, "IMEI: ${sn.trim()}") }
                }
            } else {
                // 58 mm y Moderno: el nombre completo y debajo cantidad x precio con su importe.
                if (!modern) t.pair("DESCRIPCIÓN", "IMPORTE", Style.Bold)
                items.forEach {
                    t.left(itemName(it), if (modern) Style.Bold else Style.Normal, hang = 0)
                    t.pair("  " + (byWeight(it) ?: "${it.qty.fmtQty()} x ${Money.plain(it.price)}"), Money.plain(Math.round(it.qty * it.price)) + mark(it))
                    before(it)?.let { b -> t.indented(2, b) }
                    detailOf(it)?.let { d -> t.indented(2, d) }
                    it.serials.split(',').filter { sn -> sn.isNotBlank() }.forEach { sn -> t.indented(2, "IMEI: ${sn.trim()}") }
                }
            }
            if (modern) t.separator('.') else t.separator()
            if (mixed) {
                // El ITBIS de cada tasa (cuadra con el de la venta) y lo exento.
                val calc = com.vitrinapos.data.Totals.compute(items.map { com.vitrinapos.data.LineInput(it.qty, it.price, it.taxable == 1L, it.taxRate) },
                    sale.discount, s.taxRate, sale.taxIncluded == 1L)
                val byRate = calc.byRate.toMutableMap()
                val diff = sale.tax - byRate.values.sum()
                if (diff != 0L) byRate.maxByOrNull { it.value }?.key?.let { k -> byRate[k] = byRate.getValue(k) + diff }
                totals(t, s, sale.gross, sale.discount, sale.tax, sale.total, sale.taxIncluded == 1L, byRate, calc.exempt)
            } else totals(t, s, sale.gross, sale.discount, sale.tax, sale.total, sale.taxIncluded == 1L, rate = items.firstOrNull()?.let(::rateOf)?.takeIf { it > 0 })
            // Ofertas: lo que se ahorró el cliente con todas las ofertas de la venta.
            val saved = items.sumOf { if (it.listPrice > it.price && it.price > 0) Math.round((it.listPrice - it.price) * it.qty) else 0L }
            if (saved > 0) t.pair("Ahorraste", Money.plain(saved), Style.Bold)
            // Farmacia: lo que cubre el seguro y lo que paga el cliente (1.72).
            val ins = insurance?.takeIf { sale.insured > 0 }
            if (ins != null) {
                if (modern) t.separator('.') else t.separator()
                t.pair("Cubre ${ins.insurerName.uppercase()}", "-" + Money.plain(sale.insured))
                t.left("Afiliado ${ins.affiliate}")
                t.left("Autorización ${ins.authCode}")
                t.pair("PAGA EL CLIENTE", Money.plain(sale.total - sale.insured), Style.Bold)
            }
            // Pago.
            val units = items.sumOf { it.qty }
            val parts = pays.filter { it.amount > 0 }
            // Saldo a favor: lo que se pagó con el saldo del cliente y el cambio que se quedó como saldo.
            val kept = credits.filter { it.kind == com.vitrinapos.data.ClientCredits.CHANGE }.sumOf { it.amount }
            if (sale.creditPaid > 0) t.pair("Pagado con saldo a favor", Money.plain(sale.creditPaid))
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
                t.pair(if (modern) "Pago en efectivo" else "Efectivo", Money.plain(sale.received))
                t.pair(if (modern) "Su cambio" else "Cambio", Money.plain(sale.changeDue), Style.Bold)
                if (kept > 0) t.pair("Cambio a saldo a favor", Money.plain(kept))
            } else if (sale.paymentMethod == PaymentMethods.CREDIT) {
                t.pair("Forma de pago", "A crédito")
                if (sale.received > 0) t.pair("Abono inicial", Money.plain(sale.received))
                t.pair("Pendiente", Money.plain(sale.balance), Style.Bold)
                sale.dueAt?.let { t.pair("Vence", Time.date(it)) }
            } else {
                t.pair("Forma de pago", sale.paymentMethod)
            }
            // Lo que le queda de saldo a favor al cliente después de esta venta.
            if (sale.creditPaid > 0 || kept > 0) credits.maxByOrNull { it.id }?.let { t.pair("Saldo a favor restante", Money.plain(it.balance), Style.Bold) }
            t.pair("Artículos", units.fmtQty())
            if (!modern) t.separator('=')
            if (ecf != null) fiscalFoot(t, s, ecf)
            if (repair != null) {
                if (modern) { t.blank(); t.band("GARANTÍA") } else t.separator()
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
            return t
        }

        /** Comprobante de recepción de un equipo en el taller. */
        /** Corte de caja al cerrar. */
        fun forCashClose(
            s: AppSettings, opened: Long, closed: Long, sm: com.vitrinapos.data.Repository.CashSummary, counted: Long,
            user: String, notes: String, bills: List<Pair<Long, Int>> = emptyList(), branch: com.vitrinapos.db.Branch? = null,
        ): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.separator()
            t.title("CORTE DE CAJA")
            t.pair("Apertura", Time.dateTime(opened))
            t.pair("Cierre", Time.dateTime(closed))
            if (user.isNotBlank()) t.left("Cerró: $user")
            t.separator()
            t.pair("Efectivo inicial", Money.plain(sm.opening))
            t.pair("Ventas en efectivo", Money.plain(sm.cashSales))
            if (sm.ins > 0) t.pair("Entradas", Money.plain(sm.ins))
            if (sm.creditIn > 0) t.pair("Saldo a favor recibido", Money.plain(sm.creditIn))
            if (sm.outs > 0) t.pair("Gastos y retiros", "-" + Money.plain(sm.outs))
            if (sm.creditOut > 0) t.pair("Saldo a favor devuelto", "-" + Money.plain(sm.creditOut))
            if (sm.collected > 0) t.pair("Abonos en efectivo", Money.plain(sm.collected))
            if (sm.refunds > 0) t.pair("Devoluciones", "-" + Money.plain(sm.refunds))
            if (sm.deposits > 0) t.pair("Depositado al banco", "-" + Money.plain(sm.deposits))
            t.pair("Debe haber", Money.plain(sm.expected), Style.Bold)
            t.separator()
            if (bills.isNotEmpty()) {
                bills.filter { it.second > 0 }.forEach { (v, n) -> t.pair("   ${Money.plain(v)} x $n", Money.plain(v * n)) }
            }
            t.pair("Contado", Money.plain(counted), Style.Bold)
            val diff = counted - sm.expected
            t.pair(if (diff == 0L) "Cuadra" else if (diff > 0) "Sobrante" else "Faltante", Money.plain(kotlin.math.abs(diff)), Style.Bold)
            t.separator()
            t.pair("Tarjeta", Money.plain(sm.cardSales))
            t.pair("Transferencia", Money.plain(sm.transferSales))
            if (sm.creditSales > 0) t.pair("Ventas a crédito", Money.plain(sm.creditSales))
            if (notes.isNotBlank()) { t.separator(); t.left("Nota: $notes") }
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
            t.separator()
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
            t.separator()
            t.center(when (items.size) { 0 -> "No hay productos con número"; 1 -> "1 producto"; else -> "${items.size} productos" })
            if (items.any { it.key == null }) t.center("Tecla \"-\": su número pasa de 112; se llama en la báscula por su código.")
            return t
        }

        /** Tarjeta de regalo: un paquete de sesiones que alguien le regaló al cliente. */
        /** Tarjeta de regalo de un lote, en la impresora de tickets: lo que regala, su QR y su código. */
        fun forGiftCard(s: AppSettings, g: com.vitrinapos.data.GiftCardInfo, branch: com.vitrinapos.db.Branch? = null): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.separator('=')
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
            t.separator('=')
            if (g.batch.message.isNotBlank()) t.center(g.batch.message)
            t.center("No se cambia por efectivo. Preséntela al usarla.")
            footer(t, s)
            return t
        }

        fun forGift(s: AppSettings, pack: com.vitrinapos.db.ClientPackage, recipient: String, branch: com.vitrinapos.db.Branch? = null): Ticket {
            val t = of(s)
            header(t, s, branch = branch)
            t.separator('=')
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
            t.separator('=')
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
            t.separator('=')
            t.title("COMPROBANTE DE SESIÓN")
            if (use.status == com.vitrinapos.data.SpaStatus.VOID) t.center("*** ANULADA ***", Style.Bold)
            t.pair(Time.date(use.createdAt), Time.time(use.createdAt))
            t.left("Cliente: $clientName")
            listOf(use.therapist.takeIf { it.isNotBlank() }?.let { "Terapeuta: $it" }, use.room.takeIf { it.isNotBlank() }).filterNotNull()
                .takeIf { it.isNotEmpty() }?.let { t.left(it.joinToString(" · ")) }
            t.separator()
            t.left(pack.name, Style.Bold)
            t.pair("Sesión de hoy", "${use.number} de ${pack.sessions}")
            if (use.note.isNotBlank()) t.left("Nota: ${use.note}")
            t.separator()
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
            t.separator('=')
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
            t.separator()
            t.title("RECIBO DE ABONO")
            if (voided) t.center("*** ANULADO ***", Style.Bold)
            t.pair("Recibo #${first.number.toString().padStart(4, '0')}", Time.dateTime(first.createdAt))
            t.left("Cliente: $clientName")
            if (first.userName.isNotBlank()) t.left("Recibió: ${first.userName}")
            t.separator()
            rows.forEach { r -> t.pair("Venta #${(saleNumbers[r.saleId] ?: r.saleId).toString().padStart(4, '0')}", Money.plain(r.amount)) }
            t.separator()
            t.pair("ABONADO", Money.plain(rows.sumOf { it.amount }), Style.Bold)
            t.pair("Forma de pago", first.method)
            if (first.note.isNotBlank()) t.left("Nota: ${first.note}")
            t.separator()
            previous?.let { t.pair("Saldo anterior", Money.plain(it)) }
            t.pair(if (previous != null) "Saldo pendiente" else "Saldo pendiente hoy", Money.plain(balance), Style.Bold)
            if (balance == 0L) t.center("¡Cuenta saldada! Gracias")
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
            t.separator()
            t.title("COMPROBANTE DE RECEPCIÓN")
            t.center(com.vitrinapos.data.repairCode(r.number), Style.Big)
            t.separator()
            t.pair("Fecha", Time.dateTime(r.createdAt))
            t.left("Cliente: ${r.clientName}")
            if (r.clientPhone.isNotBlank()) t.left("Tel.: ${com.vitrinapos.data.Phones.display(r.clientPhone, s.whatsappCountry)}")
            t.left("Equipo: ${com.vitrinapos.data.DeviceTypes.label(r.deviceType)} ${listOf(r.brand, r.model).filter { it.isNotBlank() }.joinToString(" ")}".trim())
            if (r.serial.isNotBlank()) t.left("${if (r.deviceType == com.vitrinapos.data.DeviceTypes.PHONE) "IMEI" else "Serie"}: ${r.serial}")
            if (r.color.isNotBlank()) t.left("Color: ${r.color}")
            if (r.problem.isNotBlank()) t.left("Falla: ${r.problem}")
            repairConditionLines(r.conditionText, r.accessories).forEach { t.left(it) }
            t.separator()
            if (r.estimate > 0) t.pair("Presupuesto", Money.format(r.estimate, sym))
            if (r.diagnosisFee > 0) t.pair("Diagnóstico", Money.format(r.diagnosisFee, sym))
            if (r.deposit > 0) t.pair("Abono", Money.format(r.deposit, sym))
            if (r.estimate > 0 && r.deposit > 0) t.pair("Saldo estimado", Money.format(com.vitrinapos.data.repairBalance(r.estimate, r.deposit), sym), Style.Bold)
            r.estimatedAt?.let { t.pair("Entrega estimada", Time.date(it)) }
            if (r.technician.isNotBlank()) t.pair("Técnico", r.technician)
            if (r.receivedBy.isNotBlank()) t.pair("Recibió", r.receivedBy)
            t.separator()
            if (statusLink != null) {
                t.qr(statusLink)
                t.center("Escanea para ver cómo va tu equipo")
                t.blank()
            } else t.qr(com.vitrinapos.data.repairCode(r.number))
            if (s.repairTerms.isNotBlank()) t.center(s.repairTerms)
            if (r.diagnosisFee > 0) t.center("Si no aprueba la reparación, se cobra el diagnóstico.")
            t.center("Equipos no retirados en ${s.repairAbandonDays} días se consideran abandonados.")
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
            t.separator()
            t.center("SU TURNO")
            t.center(com.vitrinapos.data.Washes.turn(w.number), Style.Big)
            if (ahead > 0) t.center("$ahead ${if (ahead == 1) "vehículo" else "vehículos"} delante" + (if (waitMin > 0) " · aprox. $waitMin min" else ""))
            else if (w.status == com.vitrinapos.data.WashStatus.QUEUE) t.center("¡Es el siguiente!")
            t.separator()
            t.pair("Fecha", Time.dateTime(w.createdAt))
            if (w.plate.isNotBlank()) t.pair("Placa", w.plate, Style.Bold)
            val vehicle = listOf(com.vitrinapos.data.VehicleType.of(w.vehicleType).label, w.model, w.color.lowercase()).filter { it.isNotBlank() }.joinToString(" ")
            t.kv("Vehículo", vehicle)
            if (w.clientName.isNotBlank()) t.kv("Cliente", w.clientName)
            t.separator()
            com.vitrinapos.data.WashItems.parse(w.items).forEach { i ->
                t.pair(if (i.qty != 1.0) "${i.qty.fmtQty()} x ${i.name}" else i.name, Money.plain(Math.round(i.price * i.qty)))
            }
            t.pair("TOTAL", Money.format(w.total, sym), Style.Bold)
            if (w.saleId != null) t.center("PAGADO")
            if (w.reward == 1L) t.center("¡Lavado gratis por sus sellos!", Style.Bold)
            else if (stampLine != null) t.center(stampLine)
            t.separator()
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
            t.separator()
            if (o.clientName.isNotBlank() && o.clientName != com.vitrinapos.data.Orders.WALK_IN && o.clientName != name) t.kv("Cliente", o.clientName)
            com.vitrinapos.data.Orders.items(o).forEach { l ->
                t.left(l.name)
                t.pair("${l.qty.fmtQty()} x ${Money.plain(l.price)}", Money.plain(Math.round(l.qty * l.price)))
            }
            t.separator()
            t.pair("TOTAL", Money.format(o.total, sym), Style.Bold)
            t.separator()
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
            t.separator()
            t.title("PAGO DE LAVADOR")
            t.center(w.name, Style.Big)
            t.center(period)
            t.separator()
            w.tickets.forEach { x ->
                t.pair("${com.vitrinapos.data.Washes.turn(x.number)} ${x.plate}".trim(), Money.plain(x.total))
                if (x.tip > 0) t.pair("   Propina", Money.plain(x.tip))
            }
            t.separator()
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
            t.separator()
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

        fun forBookingPoster(s: AppSettings, url: String, what: String): Ticket {
            val t = of(s)
            header(t, s)
            t.separator()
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

        /** Ticket de prueba: sirve también de muestra del diseño elegido (con un artículo y los totales). */
        fun test(s: AppSettings): Ticket {
            val t = of(s)
            val modern = t.design == Design.MODERN
            header(t, s)
            if (modern) t.blank() else t.separator('=')
            t.title("TICKET DE PRUEBA")
            t.left("Diseño: ${t.design.title} · Papel ${s.paperWidthMm} mm (${s.ticketChars} letras)")
            t.left("Acentos: á é í ó ú ñ Ñ ¿? ¡!")
            if (modern) { t.blank(); t.band("ARTÍCULOS", Align.Left) } else { t.separator(); t.pair("DESCRIPCIÓN", "IMPORTE", Style.Bold) }
            t.left("Artículo de ejemplo", if (modern) Style.Bold else Style.Normal)
            t.pair("  2 x ${Money.plain(61725)}", Money.plain(123450))
            if (modern) t.separator('.') else t.separator()
            val tax = Math.round(123450 - 123450 / (1 + s.taxRate / 100))
            totals(t, s, 123450, 0, tax, 123450, true)
            if (!modern) t.separator('=')
            if (s.ticketBarcode) { t.blank(); t.barcode(saleCode(123)) }
            footer(t, s)
            return t
        }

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
            t.separator()
            t.center("Si lees esto, la impresora quedó lista.", Style.Bold)
            return t
        }

        /** Encabezado: logo, nombre en letra grande y los datos del negocio. Con [branch], los de esa sucursal. */
        private fun header(t: Ticket, s: AppSettings, fiscal: Boolean = false, branch: com.vitrinapos.db.Branch? = null) {
            if (s.ticketLogo && !s.logoPath.isNullOrBlank()) t.logo()
            t.center(s.businessName.ifBlank { "Mi Tienda" }, Style.Big)
            if (branch != null && branch.id != com.vitrinapos.data.MAIN_BRANCH) t.center(branch.name, Style.Bold)
            if (s.businessTagline.isNotBlank()) t.center(s.businessTagline)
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
            if (t.design == Design.MODERN) t.blank() else t.separator()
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
            byRate: Map<Double, Long>? = null, exempt: Long = 0, rate: Double? = null,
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
                t.center("TOTAL A PAGAR", Style.Bold)
                val amount = Money.format(total, s.currencySymbol)
                if (amount.length <= t.width / 2) t.center(amount, Style.Big) else t.center(amount, Style.Bold)
                t.blank()
                return
            }
            // Ordenado: los importes con sangría, alineados a la derecha, y el total en una franja negra.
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
            val amount = Money.format(total, s.currencySymbol)
            if ("TOTAL".length + amount.length + 1 <= t.width / 2) {
                t.pair("TOTAL", amount, Style.Big, inverse = true)
            } else {
                // 58 mm: el título en una franja y el importe grande debajo, también en negro.
                t.pair("TOTAL A PAGAR", s.currencySymbol.trim(), Style.Bold, inverse = true)
                val plain = Money.plain(total)
                if (plain.length <= t.width / 2) t.lines += Line(plain, Style.Big, Align.Right, inverse = true)
                else t.lines += Line(plain, Style.Bold, Align.Right, inverse = true)
            }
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
