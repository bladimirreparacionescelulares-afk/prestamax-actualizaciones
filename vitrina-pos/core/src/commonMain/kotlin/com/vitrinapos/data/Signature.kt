package com.vitrinapos.data

/**
 * Una firma hecha en la pantalla, guardada como trazos (no como imagen): ocupa poco, llega a todos los equipos con
 * los demás datos y se dibuja nítida en el PDF a cualquier tamaño.
 * Formato: "S1;" y los trazos separados por "|"; cada trazo, puntos "x,y" separados por espacios (enteros, ancho 1000).
 */
object Signature {
    const val EMPLOYEE = "EMPLOYEE"
    const val BUSINESS = "BUSINESS"
    const val MAX = 60_000

    data class Pt(val x: Float, val y: Float)

    fun encode(strokes: List<List<Pt>>, width: Float): String {
        if (width <= 0f) return ""
        val k = 1000f / width
        return "S1;" + strokes.filter { it.isNotEmpty() }.joinToString("|") { s ->
            // Puntos casi iguales seguidos no hacen falta.
            val out = mutableListOf<Pt>()
            for (p in s) if (out.isEmpty() || kotlin.math.abs(out.last().x - p.x) * k >= 2f || kotlin.math.abs(out.last().y - p.y) * k >= 2f || p == s.last()) out += p
            out.joinToString(" ") { "${(it.x * k).toInt()},${(it.y * k).toInt()}" }
        }
    }

    fun decode(s: String): List<List<Pt>> {
        if (!s.startsWith("S1;")) return emptyList()
        return s.removePrefix("S1;").split('|').map { st ->
            st.split(' ').mapNotNull { p -> p.split(',').takeIf { it.size == 2 }?.let { (x, y) -> x.toFloatOrNull()?.let { a -> y.toFloatOrNull()?.let { b -> Pt(a, b) } } } }
        }.filter { it.isNotEmpty() }
    }

    /** Hay firma de verdad (no un toque suelto). */
    fun valid(s: String): Boolean {
        val st = decode(s)
        val pts = st.flatten()
        if (pts.size < 6) return false
        val w = pts.maxOf { it.x } - pts.minOf { it.x }; val h = pts.maxOf { it.y } - pts.minOf { it.y }
        return w >= 40f || h >= 40f
    }

    /** Los trazos acomodados dentro de un cuadro (x, y, ancho, alto), sin deformarlos y centrados. */
    fun fit(s: String, x: Float, y: Float, w: Float, h: Float): List<List<Pt>> {
        val st = decode(s)
        val pts = st.flatten()
        if (pts.isEmpty()) return emptyList()
        val minX = pts.minOf { it.x }; val maxX = pts.maxOf { it.x }; val minY = pts.minOf { it.y }; val maxY = pts.maxOf { it.y }
        val bw = (maxX - minX).coerceAtLeast(1f); val bh = (maxY - minY).coerceAtLeast(1f)
        val k = minOf(w / bw, h / bh)
        val ox = x + (w - bw * k) / 2; val oy = y + (h - bh * k) / 2
        return st.map { t -> t.map { Pt(ox + (it.x - minX) * k, oy + (it.y - minY) * k) } }
    }
}
