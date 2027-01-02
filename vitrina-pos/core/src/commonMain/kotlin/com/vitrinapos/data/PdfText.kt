package com.vitrinapos.data

import java.io.ByteArrayOutputStream

/**
 * El texto de un PDF con su posición, sin librerías (sirve en el celular sin agrandar la app): los objetos del archivo
 * (también los que vienen comprimidos en flujos de objetos), las páginas, lo que se pinta en cada una (texto, formas
 * guardadas) y las letras con su tabla ToUnicode, su codificación (WinAnsi, diferencias) y sus anchos.
 *
 * Lo justo para los reportes de inventario que imprimen los programas de punto de venta. Un PDF que es solo una foto
 * escaneada no trae texto: entonces [Result.runs] sale vacío.
 */
object PdfText {
    const val PASSWORD = "Este PDF tiene contraseña: ábrelo y guárdalo sin contraseña, o expórtalo a Excel"
    const val NOT_PDF = "Este archivo no es un PDF que se pueda leer"

    class Result(val runs: List<PdfTable.Run>, val pages: Int)

    fun read(bytes: ByteArray): Result = Doc(bytes).text()

    // ---------- Objetos ----------

    private class Name(val n: String) { override fun toString() = "/$n"; override fun equals(other: Any?) = other is Name && other.n == n; override fun hashCode() = n.hashCode() }
    private class Str(val b: ByteArray)
    private class Ref(val num: Int, val gen: Int)
    private class Stream(val dict: Map<String, Any?>, val raw: ByteArray)
    private class Op(val op: String)

    private class Lexer(val b: ByteArray, var p: Int = 0, val end: Int = b.size) {
        fun ws(c: Int) = c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32
        fun delim(c: Int) = c == '('.code || c == ')'.code || c == '<'.code || c == '>'.code || c == '['.code || c == ']'.code ||
            c == '{'.code || c == '}'.code || c == '/'.code || c == '%'.code
        fun at(i: Int) = if (i < end) b[i].toInt() and 0xFF else -1

        fun skipWs() {
            while (p < end) {
                val c = at(p)
                if (ws(c)) p++
                else if (c == '%'.code) { while (p < end && at(p) != 10 && at(p) != 13) p++ }
                else break
            }
        }

        /** El siguiente objeto (o un operador como [Op]); null al final. ']' y '>>' salen como Op. */
        fun next(refs: Boolean = true): Any? {
            skipWs()
            if (p >= end) return EOF
            val c = at(p)
            when (c) {
                '/'.code -> {
                    p++
                    val sb = StringBuilder()
                    while (p < end && !ws(at(p)) && !delim(at(p))) {
                        if (at(p) == '#'.code && p + 2 < end) { sb.append(((hex(at(p + 1)) shl 4) or hex(at(p + 2))).toChar()); p += 3 }
                        else { sb.append(at(p).toChar()); p++ }
                    }
                    return Name(sb.toString())
                }
                '('.code -> return Str(literal())
                '<'.code -> {
                    if (at(p + 1) == '<'.code) {
                        p += 2
                        val m = LinkedHashMap<String, Any?>()
                        while (true) {
                            val k = next(refs)
                            if (k === EOF || (k is Op && k.op == ">>")) break
                            if (k !is Name) continue
                            val v = next(refs)
                            if (v is Op && v.op == ">>") { m[k.n] = null; break }
                            m[k.n] = v
                        }
                        return m
                    }
                    p++
                    val out = ByteArrayOutputStream()
                    var hi = -1
                    while (p < end && at(p) != '>'.code) {
                        val h = hex(at(p)); p++
                        if (h < 0) continue
                        if (hi < 0) hi = h else { out.write((hi shl 4) or h); hi = -1 }
                    }
                    if (hi >= 0) out.write(hi shl 4)
                    p++
                    return Str(out.toByteArray())
                }
                '>'.code -> { p += if (at(p + 1) == '>'.code) 2 else 1; return Op(">>") }
                '['.code -> {
                    p++
                    val list = ArrayList<Any?>()
                    while (true) {
                        val v = next(refs)
                        if (v === EOF || (v is Op && v.op == "]")) break
                        list += v
                    }
                    return list
                }
                ']'.code -> { p++; return Op("]") }
                '{'.code, '}'.code -> { p++; return Op(c.toChar().toString()) }
                ')'.code -> { p++; return next(refs) }
            }
            // Número o palabra.
            val start = p
            while (p < end && !ws(at(p)) && !delim(at(p))) p++
            if (p == start) { p++; return next(refs) }
            val w = String(b, start, p - start, Charsets.ISO_8859_1)
            val num = if (w[0].isDigit() || w[0] == '-' || w[0] == '+' || w[0] == '.') w.toDoubleOrNull() else null
            if (num != null) {
                // "12 0 R": una referencia.
                if (refs && num >= 0 && num == Math.floor(num) && !w.contains('.')) {
                    val save = p
                    skipWs()
                    val s2 = p
                    while (p < end && at(p) in '0'.code..'9'.code) p++
                    if (p > s2) {
                        val gen = String(b, s2, p - s2, Charsets.ISO_8859_1).toIntOrNull()
                        skipWs()
                        if (gen != null && at(p) == 'R'.code && (p + 1 >= end || ws(at(p + 1)) || delim(at(p + 1)))) { p++; return Ref(num.toInt(), gen) }
                    }
                    p = save
                }
                return num
            }
            return when (w) { "true" -> true; "false" -> false; "null" -> null; else -> Op(w) }
        }

        private fun literal(): ByteArray {
            p++ // (
            val out = ByteArrayOutputStream()
            var depth = 1
            while (p < end) {
                val c = at(p); p++
                when (c) {
                    '\\'.code -> {
                        val e = at(p); p++
                        when (e) {
                            'n'.code -> out.write(10); 'r'.code -> out.write(13); 't'.code -> out.write(9)
                            'b'.code -> out.write(8); 'f'.code -> out.write(12)
                            13 -> { if (at(p) == 10) p++ }
                            10 -> {}
                            in '0'.code..'7'.code -> {
                                var v = e - '0'.code
                                repeat(2) { if (at(p) in '0'.code..'7'.code) { v = v * 8 + (at(p) - '0'.code); p++ } }
                                out.write(v and 0xFF)
                            }
                            else -> if (e >= 0) out.write(e)
                        }
                    }
                    '('.code -> { depth++; out.write(c) }
                    ')'.code -> { depth--; if (depth == 0) return out.toByteArray(); out.write(c) }
                    else -> out.write(c)
                }
            }
            return out.toByteArray()
        }

        companion object {
            val EOF = Any()
            fun hex(c: Int) = when (c) { in '0'.code..'9'.code -> c - '0'.code; in 'a'.code..'f'.code -> c - 'a'.code + 10; in 'A'.code..'F'.code -> c - 'A'.code + 10; else -> -1 }
        }
    }

    // ---------- Documento ----------

    private class Doc(val b: ByteArray) {
        val objs = HashMap<Int, Any?>()
        val trailers = ArrayList<Map<String, Any?>>()

        init {
            val text = String(b, Charsets.ISO_8859_1)
            if (!text.substring(0, minOf(text.length, 1024)).contains("%PDF-")) throw IllegalStateException(NOT_PDF)
            val re = Regex("(\\d+)\\s+(\\d+)\\s+obj\\b")
            var from = 0
            val streams = ArrayList<Stream>()
            while (true) {
                val m = re.find(text, from) ?: break
                val num = m.groupValues[1].toIntOrNull()
                val lx = Lexer(b, m.range.last + 1)
                val o = runCatching { lx.next() }.getOrNull()
                var after = lx.p
                var value: Any? = o
                if (o is Map<*, *>) {
                    lx.skipWs()
                    val save = lx.p
                    val kw = runCatching { lx.next(false) }.getOrNull()
                    if (kw is Op && kw.op == "stream") {
                        var s = lx.p
                        if (lx.at(s) == 13) s++
                        if (lx.at(s) == 10) s++
                        @Suppress("UNCHECKED_CAST") val dict = o as Map<String, Any?>
                        val len = (dict["Length"] as? Double)?.toInt()
                        val e = if (len != null && s + len <= b.size && text.startsWith("endstream", skipWs(text, s + len))) s + len
                            else text.indexOf("endstream", s).let { if (it < 0) b.size else it }
                        var e2 = e
                        if (len == null) { while (e2 > s && (b[e2 - 1].toInt() == 10 || b[e2 - 1].toInt() == 13)) e2-- }
                        val st = Stream(dict, b.copyOfRange(s, e2))
                        value = st
                        if ((dict["Type"] as? Name)?.n == "ObjStm") streams += st
                        if ((dict["Type"] as? Name)?.n == "XRef") trailers += dict
                        after = text.indexOf("endstream", e).let { if (it < 0) b.size else it + 9 }
                    } else lx.p = save
                }
                if (num != null) objs[num] = value
                from = maxOf(after, m.range.last + 1).coerceAtMost(text.length)
                if (from >= text.length) break
            }
            // Los objetos comprimidos (PDF 1.5+): los de afuera mandan.
            for (st in streams) runCatching {
                val data = decode(st)
                val n = (st.dict["N"] as? Double)?.toInt() ?: 0
                val first = (st.dict["First"] as? Double)?.toInt() ?: 0
                val head = Lexer(data, 0, minOf(first, data.size))
                val pairs = (0 until n).mapNotNull { (head.next(false) as? Double)?.toInt()?.let { a -> (head.next(false) as? Double)?.toInt()?.let { a to it } } }
                for ((num, off) in pairs) if (!objs.containsKey(num)) objs[num] = Lexer(data, first + off).next()
            }
            // Los trailer clásicos.
            var t = text.indexOf("trailer")
            while (t >= 0) {
                val lx = Lexer(b, t + 7)
                @Suppress("UNCHECKED_CAST") (runCatching { lx.next() }.getOrNull() as? Map<String, Any?>)?.let { trailers += it }
                t = text.indexOf("trailer", t + 7)
            }
        }

        private fun skipWs(t: String, i: Int): Int { var k = i; while (k < t.length && t[k].isWhitespace()) k++; return k }

        fun get(o: Any?, depth: Int = 0): Any? = if (o is Ref && depth < 32) get(objs[o.num], depth + 1) else o
        @Suppress("UNCHECKED_CAST") fun dict(o: Any?): Map<String, Any?>? = when (val v = get(o)) { is Map<*, *> -> v as Map<String, Any?>; is Stream -> v.dict; else -> null }
        fun list(o: Any?): List<Any?>? = get(o) as? List<Any?>
        fun num(o: Any?): Double? = get(o) as? Double
        fun name(o: Any?): String? = (get(o) as? Name)?.n

        fun decode(s: Stream): ByteArray {
            var data = s.raw
            val filters = when (val f = get(s.dict["Filter"])) { is Name -> listOf(f.n); is List<*> -> f.mapNotNull { name(it) }; else -> emptyList() }
            val parms = when (val p = get(s.dict["DecodeParms"])) { is List<*> -> p.map { dict(it) }; else -> listOf(dict(p)) }
            filters.forEachIndexed { i, f ->
                data = when (f) {
                    "FlateDecode", "Fl" -> predict(inflate(data), parms.getOrNull(i))
                    "LZWDecode", "LZW" -> predict(lzw(data), parms.getOrNull(i))
                    "ASCIIHexDecode", "AHx" -> asciiHex(data)
                    "ASCII85Decode", "A85" -> ascii85(data)
                    else -> return data // imágenes: no se necesitan
                }
            }
            return data
        }

        fun text(): Result {
            val root = trailers.firstNotNullOfOrNull { it["Root"] }
            if (trailers.any { it["Encrypt"] != null }) throw IllegalStateException(PASSWORD)
            val catalog = dict(root) ?: objs.values.mapNotNull { dict(it) }.firstOrNull { name(it["Type"]) == "Catalog" } ?: throw IllegalStateException(NOT_PDF)
            val pages = ArrayList<Pair<Map<String, Any?>, Map<String, Any?>?>>()
            fun walk(node: Any?, res: Map<String, Any?>?, box: List<Any?>?, depth: Int) {
                val d = dict(node) ?: return
                if (depth > 64) return
                val r = dict(d["Resources"]) ?: res
                val mb = list(d["MediaBox"]) ?: box
                val kids = list(d["Kids"])
                if (kids != null && name(d["Type"]) != "Page") kids.forEach { walk(it, r, mb, depth + 1) }
                else pages += (d + mapOf("MediaBox" to mb)) to r
            }
            walk(catalog["Pages"], null, null, 0)
            val runs = ArrayList<PdfTable.Run>()
            pages.forEachIndexed { i, (page, res) ->
                val box = list(page["MediaBox"])?.mapNotNull { num(it) }
                val top = box?.getOrNull(3)?.toFloat() ?: 842f
                val content = when (val c = get(page["Contents"])) {
                    is Stream -> decode(c)
                    is List<*> -> c.mapNotNull { get(it) as? Stream }.fold(ByteArrayOutputStream()) { acc, s -> acc.write(decode(s)); acc.write(10); acc }.toByteArray()
                    else -> ByteArray(0)
                }
                runCatching { Painter(this, i + 1, top, runs).run(content, res, Mat.ID, 0) }
            }
            return Result(runs, pages.size)
        }

        val fontCache = HashMap<Any, Font>()
        fun font(o: Any?): Font {
            val key: Any = (o as? Ref)?.num ?: System.identityHashCode(get(o))
            return fontCache.getOrPut(key) { runCatching { Font.of(this, dict(o) ?: emptyMap()) }.getOrElse { Font.fallback() } }
        }
    }

    // ---------- Matrices ----------

    private class Mat(val a: Float, val b: Float, val c: Float, val d: Float, val e: Float, val f: Float) {
        /** this × m */
        fun times(m: Mat) = Mat(a * m.a + b * m.c, a * m.b + b * m.d, c * m.a + d * m.c, c * m.b + d * m.d, e * m.a + f * m.c + m.e, e * m.b + f * m.d + m.f)
        fun x(px: Float, py: Float) = px * a + py * c + e
        fun y(px: Float, py: Float) = px * b + py * d + f
        companion object {
            val ID = Mat(1f, 0f, 0f, 1f, 0f, 0f)
            fun t(x: Float, y: Float) = Mat(1f, 0f, 0f, 1f, x, y)
        }
    }

    // ---------- Lo que se pinta ----------

    private class Painter(val doc: Doc, val page: Int, val top: Float, val out: MutableList<PdfTable.Run>) {
        private class G(var ctm: Mat, var font: Font? = null, var fs: Float = 0f, var tc: Float = 0f, var tw: Float = 0f, var th: Float = 1f, var tl: Float = 0f, var rise: Float = 0f) {
            fun copy() = G(ctm, font, fs, tc, tw, th, tl, rise)
        }

        fun run(content: ByteArray, res: Map<String, Any?>?, ctm: Mat, depth: Int) {
            if (depth > 8) return
            val lx = Lexer(content)
            val stack = ArrayList<G>()
            var g = G(ctm)
            var tm = Mat.ID
            var tlm = Mat.ID
            val args = ArrayList<Any?>()
            val fonts = doc.dict(res?.get("Font"))
            fun f(i: Int) = (args.getOrNull(i) as? Double)?.toFloat() ?: 0f
            fun td(x: Float, y: Float) { tlm = Mat.t(x, y).times(tlm); tm = tlm }
            fun show(s: ByteArray) {
                val font = g.font ?: return
                val m = tm.times(g.ctm)
                val size = g.fs * Math.hypot(m.c.toDouble(), m.d.toDouble()).toFloat()
                var adv = 0f
                var word = StringBuilder()
                var wordStart = 0f
                fun flush(endAdv: Float) {
                    if (word.isNotEmpty()) {
                        val x0 = m.x(wordStart, g.rise); val x1 = m.x(endAdv, g.rise)
                        out += PdfTable.Run(page, minOf(x0, x1), top - m.y(wordStart, g.rise), maxOf(x0, x1), size, word.toString(),
                            spaceW = font.space / 1000f * g.fs * g.th * Math.hypot(m.a.toDouble(), m.b.toDouble()).toFloat())
                        word = StringBuilder()
                    }
                }
                for ((code, uni, single) in font.codes(s)) {
                    val w = font.width(code) / 1000f * g.fs
                    val step = (w + g.tc + if (single && code == 32) g.tw else 0f) * g.th
                    when {
                        uni.isEmpty() || uni.all { it.code < 32 && !it.isWhitespace() } -> {}
                        uni.isBlank() -> flush(adv)
                        else -> { if (word.isEmpty()) wordStart = adv; word.append(uni) }
                    }
                    adv += step
                }
                flush(adv)
                tm = Mat.t(adv, 0f).times(tm)
            }
            while (true) {
                val t = lx.next(false)
                if (t === Lexer.EOF) break
                if (t !is Op) { args += t; continue }
                when (t.op) {
                    "q" -> stack += g.copy()
                    "Q" -> if (stack.isNotEmpty()) g = stack.removeAt(stack.size - 1)
                    "cm" -> g.ctm = Mat(f(0), f(1), f(2), f(3), f(4), f(5)).times(g.ctm)
                    "BT" -> { tm = Mat.ID; tlm = Mat.ID }
                    "Tf" -> { g.font = (args.getOrNull(0) as? Name)?.let { fonts?.get(it.n) }?.let { doc.font(it) } ?: Font.fallback(); g.fs = f(1) }
                    "Td" -> td(f(0), f(1))
                    "TD" -> { g.tl = -f(1); td(f(0), f(1)) }
                    "Tm" -> { tlm = Mat(f(0), f(1), f(2), f(3), f(4), f(5)); tm = tlm }
                    "T*" -> td(0f, -g.tl)
                    "TL" -> g.tl = f(0)
                    "Tc" -> g.tc = f(0)
                    "Tw" -> g.tw = f(0)
                    "Tz" -> g.th = f(0) / 100f
                    "Ts" -> g.rise = f(0)
                    "Tj" -> (args.lastOrNull() as? Str)?.let { show(it.b) }
                    "'" -> { td(0f, -g.tl); (args.lastOrNull() as? Str)?.let { show(it.b) } }
                    "\"" -> { g.tw = f(0); g.tc = f(1); td(0f, -g.tl); (args.lastOrNull() as? Str)?.let { show(it.b) } }
                    "TJ" -> (args.lastOrNull() as? List<*>)?.forEach { e ->
                        when (e) {
                            is Str -> show(e.b)
                            is Double -> tm = Mat.t(-e.toFloat() / 1000f * g.fs * g.th, 0f).times(tm)
                        }
                    }
                    "Do" -> {
                        val xo = (args.lastOrNull() as? Name)?.let { doc.dict(res?.get("XObject"))?.get(it.n) }
                        val st = doc.get(xo) as? Stream
                        if (st != null && doc.name(st.dict["Subtype"]) == "Form") {
                            val mm = doc.list(st.dict["Matrix"])?.mapNotNull { doc.num(it)?.toFloat() }?.takeIf { it.size == 6 }?.let { Mat(it[0], it[1], it[2], it[3], it[4], it[5]) } ?: Mat.ID
                            runCatching { run(doc.decode(st), doc.dict(st.dict["Resources"]) ?: res, mm.times(g.ctm), depth + 1) }
                        }
                    }
                    "BI" -> { // imagen dentro del contenido: se salta hasta EI
                        val i = indexOf(content, "ID".toByteArray(), lx.p)
                        if (i < 0) break
                        var k = i + 3
                        while (k < content.size - 2 && !(content[k] == 'E'.code.toByte() && content[k + 1] == 'I'.code.toByte() && lx.ws(content[k - 1].toInt() and 0xFF) &&
                                (k + 2 >= content.size || lx.ws(content[k + 2].toInt() and 0xFF)))) k++
                        lx.p = k + 2
                    }
                }
                args.clear()
            }
        }

        private fun indexOf(h: ByteArray, n: ByteArray, from: Int): Int {
            outer@ for (i in from..h.size - n.size) { for (j in n.indices) if (h[i + j] != n[j]) continue@outer; return i }
            return -1
        }
    }

    // ---------- Letras ----------

    private class Font(
        val twoByte: Boolean, val toUni: Map<Int, String>?, val enc: Array<String?>?, val widths: Map<Int, Float>, val dflt: Float, val space: Float,
        /** Letra de máquina sin anchos: todas iguales. */
        val fixed: Float?, val std: Boolean,
    ) {
        fun width(code: Int): Float = widths[code] ?: fixed ?: if (std) Std.helv(uni(code)) else dflt

        fun uni(code: Int): String = toUni?.get(code) ?: enc?.getOrNull(code) ?: if (twoByte) (if (code >= 32) code.toChar().toString() else "") else cp1252(code)

        /** (código, texto, ¿de un byte?) por cada letra. */
        fun codes(s: ByteArray): List<Triple<Int, String, Boolean>> =
            if (twoByte) (0 until s.size / 2).map { i -> val c = ((s[2 * i].toInt() and 0xFF) shl 8) or (s[2 * i + 1].toInt() and 0xFF); Triple(c, uni(c), false) }
            else s.map { b -> val c = b.toInt() and 0xFF; Triple(c, uni(c), true) }

        companion object {
            fun fallback() = Font(false, null, null, emptyMap(), 500f, 278f, null, true)

            fun of(doc: Doc, d: Map<String, Any?>): Font {
                val sub = doc.name(d["Subtype"])
                val base = doc.name(d["BaseFont"]).orEmpty().substringAfter('+')
                val mono = base.contains("Courier", true) || base.contains("Mono", true) || base.contains("Consol", true)
                val toUni = (doc.get(d["ToUnicode"]) as? Stream)?.let { runCatching { cmap(doc.decode(it)) }.getOrNull() }
                if (sub == "Type0") {
                    val desc = doc.dict(doc.list(d["DescendantFonts"])?.firstOrNull()) ?: emptyMap()
                    val dw = doc.num(desc["DW"])?.toFloat() ?: 1000f
                    val w = HashMap<Int, Float>()
                    val arr = doc.list(desc["W"]) ?: emptyList()
                    var i = 0
                    while (i < arr.size) {
                        val c1 = doc.num(arr[i])?.toInt() ?: break
                        val nx = doc.get(arr.getOrNull(i + 1))
                        if (nx is List<*>) { nx.forEachIndexed { k, v -> doc.num(v)?.let { w[c1 + k] = it.toFloat() } }; i += 2 }
                        else { val c2 = doc.num(nx)?.toInt() ?: break; val v = doc.num(arr.getOrNull(i + 2))?.toFloat() ?: dw; for (c in c1..minOf(c2, c1 + 65_535)) w[c] = v; i += 3 }
                    }
                    val spaceCode = toUni?.entries?.firstOrNull { it.value == " " }?.key
                    val space = spaceCode?.let { w[it] } ?: (dw * if (mono) 0.6f else 0.28f).coerceAtLeast(200f)
                    return Font(true, toUni, null, w, dw, space, null, false)
                }
                // Letras sencillas (Type1, TrueType, Type3): un byte por letra.
                val first = doc.num(d["FirstChar"])?.toInt() ?: 0
                var scale = 1f
                if (sub == "Type3") doc.list(d["FontMatrix"])?.firstOrNull()?.let { doc.num(it) }?.let { scale = it.toFloat() * 1000f }
                val w = HashMap<Int, Float>()
                doc.list(d["Widths"])?.forEachIndexed { k, v -> doc.num(v)?.let { w[first + k] = it.toFloat() * scale } }
                val missing = doc.dict(d["FontDescriptor"])?.get("MissingWidth")?.let { doc.num(it)?.toFloat() }
                val enc = arrayOfNulls<String>(256)
                when (val e = doc.get(d["Encoding"])) {
                    is Name -> if (e.n == "MacRomanEncoding") for (c in 128..255) enc[c] = macRoman(c)
                    is Map<*, *> -> {
                        if (doc.name(e["BaseEncoding"]) == "MacRomanEncoding") for (c in 128..255) enc[c] = macRoman(c)
                        var code = 0
                        doc.list(e["Differences"])?.forEach { v ->
                            when (val x = doc.get(v)) {
                                is Double -> code = x.toInt()
                                is Name -> { if (code in 0..255) Glyphs.uni(x.n)?.let { enc[code] = it }; code++ }
                            }
                        }
                    }
                }
                val std = w.isEmpty() && !mono
                val fixed = if (w.isEmpty() && mono) 600f else null
                val space = w[32] ?: fixed ?: if (std) 278f else (missing ?: 278f)
                return Font(false, toUni, enc, w, missing ?: if (w.isEmpty()) 556f else 500f, space, fixed, std)
            }

            /** La tabla ToUnicode: bfchar y bfrange. */
            fun cmap(data: ByteArray): Map<Int, String> {
                val m = HashMap<Int, String>()
                val lx = Lexer(data)
                val q = ArrayList<Any?>()
                fun code(s: Any?) = (s as? Str)?.b?.fold(0) { acc, x -> (acc shl 8) or (x.toInt() and 0xFF) }
                fun text(s: Any?) = (s as? Str)?.b?.let { if (it.size >= 2) String(it, Charsets.UTF_16BE) else String(it, Charsets.ISO_8859_1) }
                var mode = ""
                while (true) {
                    val t = lx.next(false)
                    if (t === Lexer.EOF) break
                    if (t is Op) {
                        when (t.op) {
                            "beginbfchar", "beginbfrange" -> { mode = t.op; q.clear() }
                            "endbfchar" -> { q.chunked(2).forEach { (a, b) -> code(a)?.let { c -> text(b)?.let { m[c] = it } } }; mode = "" }
                            "endbfrange" -> {
                                q.chunked(3).forEach { tri ->
                                    if (tri.size < 3) return@forEach
                                    val lo = code(tri[0]) ?: return@forEach; val hi = code(tri[1]) ?: return@forEach
                                    val dst = tri[2]
                                    if (dst is List<*>) dst.forEachIndexed { k, v -> text(v)?.let { m[lo + k] = it } }
                                    else (dst as? Str)?.b?.let { bytes ->
                                        for (c in lo..minOf(hi, lo + 65_535)) {
                                            val b2 = bytes.copyOf()
                                            var add = c - lo; var i = b2.size - 1
                                            while (add > 0 && i >= 0) { val s = (b2[i].toInt() and 0xFF) + add; b2[i] = (s and 0xFF).toByte(); add = s shr 8; i-- }
                                            m[c] = if (b2.size >= 2) String(b2, Charsets.UTF_16BE) else String(b2, Charsets.ISO_8859_1)
                                        }
                                    }
                                }
                                mode = ""
                            }
                        }
                    } else if (mode.isNotEmpty()) q += t
                }
                return m
            }
        }
    }

    private val cp1252Table: String = String(ByteArray(256) { it.toByte() }, charset("windows-1252"))
    private fun cp1252(c: Int): String = if (c in 0..255) cp1252Table[c].toString() else ""
    private val macTable: String? = runCatching { String(ByteArray(128) { (it + 128).toByte() }, charset("x-MacRoman")) }.getOrNull()
    private fun macRoman(c: Int): String = macTable?.getOrNull(c - 128)?.toString() ?: cp1252(c)

    /** Anchos de Helvetica (las 14 letras básicas no traen anchos en el PDF). */
    private object Std {
        private const val W = "278278355556556889667191333333389584278333278278556556556556556556556556556556278278584584584556" +
            "1015667667722722667611778722278500667556833722778667778722667611722667944667667611278278278469556333556556500556556278556556" +
            "222222500222833556556556556333500278556500722500500500334260334584"
        private val widths: IntArray = IntArray(95).also { arr ->
            var i = 0; var k = 0
            while (k < 95 && i < W.length) { val n = if (W.startsWith("1015", i)) 4 else 3; arr[k++] = W.substring(i, i + n).toInt(); i += n }
        }
        fun helv(s: String): Float {
            val ch = s.firstOrNull() ?: return 556f
            val base = java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD).first()
            return if (base.code in 32..126) widths[base.code - 32].toFloat() else 556f
        }
    }

    /** Nombres de letras más comunes (las "Differences" de la codificación). */
    private object Glyphs {
        private val names = mapOf(
            "space" to " ", "exclam" to "!", "quotedbl" to "\"", "numbersign" to "#", "dollar" to "$", "percent" to "%", "ampersand" to "&",
            "quotesingle" to "'", "quoteright" to "’", "quoteleft" to "‘", "parenleft" to "(", "parenright" to ")", "asterisk" to "*", "plus" to "+",
            "comma" to ",", "hyphen" to "-", "minus" to "-", "period" to ".", "slash" to "/", "colon" to ":", "semicolon" to ";", "less" to "<",
            "equal" to "=", "greater" to ">", "question" to "?", "at" to "@", "bracketleft" to "[", "backslash" to "\\", "bracketright" to "]",
            "asciicircum" to "^", "underscore" to "_", "grave" to "`", "braceleft" to "{", "bar" to "|", "braceright" to "}", "asciitilde" to "~",
            "zero" to "0", "one" to "1", "two" to "2", "three" to "3", "four" to "4", "five" to "5", "six" to "6", "seven" to "7", "eight" to "8", "nine" to "9",
            "aacute" to "á", "eacute" to "é", "iacute" to "í", "oacute" to "ó", "uacute" to "ú", "ntilde" to "ñ", "udieresis" to "ü",
            "Aacute" to "Á", "Eacute" to "É", "Iacute" to "Í", "Oacute" to "Ó", "Uacute" to "Ú", "Ntilde" to "Ñ", "Udieresis" to "Ü",
            "agrave" to "à", "egrave" to "è", "ograve" to "ò", "ccedilla" to "ç", "Ccedilla" to "Ç", "questiondown" to "¿", "exclamdown" to "¡",
            "degree" to "°", "ordfeminine" to "ª", "ordmasculine" to "º", "endash" to "–", "emdash" to "—", "bullet" to "•", "Euro" to "€",
            "quotedblleft" to "“", "quotedblright" to "”", "nbspace" to " ", "uni00A0" to " ", "copyright" to "©", "registered" to "®",
        )
        fun uni(n: String): String? {
            names[n]?.let { return it }
            if (n.length == 1) return n
            if (n.startsWith("uni") && n.length >= 7) n.substring(3, 7).toIntOrNull(16)?.let { return it.toChar().toString() }
            if (n.startsWith("u") && n.length in 5..7) n.substring(1).toIntOrNull(16)?.let { if (it < 0x10000) return it.toChar().toString() }
            return null
        }
    }

    // ---------- Filtros ----------

    private fun inflate(d: ByteArray): ByteArray {
        fun run(nowrap: Boolean): ByteArray {
            val inf = java.util.zip.Inflater(nowrap)
            inf.setInput(d)
            val out = ByteArrayOutputStream(d.size * 3)
            val buf = ByteArray(16_384)
            try {
                while (!inf.finished()) {
                    val n = inf.inflate(buf)
                    if (n == 0) { if (inf.needsInput() || inf.needsDictionary()) break }
                    out.write(buf, 0, n)
                }
            } catch (e: java.util.zip.DataFormatException) {
                if (out.size() == 0) throw e
            } finally { inf.end() }
            return out.toByteArray()
        }
        return runCatching { run(false) }.getOrElse { runCatching { run(true) }.getOrDefault(ByteArray(0)) }
    }

    /** Predictor PNG (flujos de objetos y de referencias). */
    private fun predict(d: ByteArray, parms: Map<String, Any?>?): ByteArray {
        val pred = (parms?.get("Predictor") as? Double)?.toInt() ?: 1
        if (pred < 10) return d
        val cols = (parms?.get("Columns") as? Double)?.toInt() ?: 1
        val colors = (parms?.get("Colors") as? Double)?.toInt() ?: 1
        val bpc = (parms?.get("BitsPerComponent") as? Double)?.toInt() ?: 8
        val bpp = maxOf(1, colors * bpc / 8)
        val row = (cols * colors * bpc + 7) / 8
        val out = ByteArrayOutputStream()
        var prev = ByteArray(row)
        var i = 0
        while (i + 1 + row <= d.size) {
            val type = d[i].toInt(); val cur = d.copyOfRange(i + 1, i + 1 + row)
            for (k in 0 until row) {
                val a = if (k >= bpp) cur[k - bpp].toInt() and 0xFF else 0
                val b = prev[k].toInt() and 0xFF
                val c = if (k >= bpp) prev[k - bpp].toInt() and 0xFF else 0
                val x = cur[k].toInt() and 0xFF
                cur[k] = when (type) {
                    1 -> x + a; 2 -> x + b; 3 -> x + (a + b) / 2
                    4 -> { val p = a + b - c; val pa = Math.abs(p - a); val pb = Math.abs(p - b); val pc = Math.abs(p - c); x + if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c }
                    else -> x
                }.toByte()
            }
            out.write(cur); prev = cur; i += 1 + row
        }
        return out.toByteArray()
    }

    private fun asciiHex(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(); var hi = -1
        for (x in d) { val c = x.toInt() and 0xFF; if (c == '>'.code) break; val h = Lexer.hex(c); if (h < 0) continue; if (hi < 0) hi = h else { out.write((hi shl 4) or h); hi = -1 } }
        if (hi >= 0) out.write(hi shl 4)
        return out.toByteArray()
    }

    private fun ascii85(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val g = IntArray(5); var n = 0
        for (x in d) {
            val c = x.toInt() and 0xFF
            if (c == '~'.code) break
            if (c == 'z'.code && n == 0) { repeat(4) { out.write(0) }; continue }
            if (c < '!'.code || c > 'u'.code) continue
            g[n++] = c - 33
            if (n == 5) { var v = 0L; for (k in 0 until 5) v = v * 85 + g[k]; for (k in 3 downTo 0) out.write(((v shr (8 * k)) and 0xFF).toInt()); n = 0 }
        }
        if (n > 1) { for (k in n until 5) g[k] = 84; var v = 0L; for (k in 0 until 5) v = v * 85 + g[k]; for (k in 0 until n - 1) out.write(((v shr (8 * (3 - k))) and 0xFF).toInt()) }
        return out.toByteArray()
    }

    private fun lzw(d: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val dict = ArrayList<ByteArray>()
        fun reset() { dict.clear(); for (i in 0..255) dict += byteArrayOf(i.toByte()); dict += ByteArray(0); dict += ByteArray(0) }
        reset()
        var bits = 9; var buf = 0L; var have = 0; var prev: ByteArray? = null
        for (x in d) {
            buf = (buf shl 8) or (x.toLong() and 0xFF); have += 8
            while (have >= bits) {
                val code = ((buf shr (have - bits)) and ((1L shl bits) - 1)).toInt(); have -= bits
                when {
                    code == 256 -> { reset(); bits = 9; prev = null }
                    code == 257 -> return out.toByteArray()
                    else -> {
                        val entry = if (code < dict.size) dict[code] else prev?.let { it + it[0] } ?: return out.toByteArray()
                        out.write(entry)
                        prev?.let { dict += it + entry[0] }
                        prev = entry
                        bits = when { dict.size >= 2047 -> 12; dict.size >= 1023 -> 11; dict.size >= 511 -> 10; else -> 9 }
                    }
                }
            }
        }
        return out.toByteArray()
    }
}
