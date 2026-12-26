package com.vitrinapos.ui.gift

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection

/**
 * Diseños de las tarjetas de regalo (3.5 × 2 pulgadas, como una tarjeta de presentación). El fondo se dibuja igual en
 * la pantalla y en la hoja para imprimir; encima van el logo, lo que regala, "Para / De", el código y el QR.
 */
data class GiftTemplate(
    val id: String, val name: String, val title: String,
    val ink: Color, val accent: Color, val logoBg: Color, val logoFg: Color, val lines: Color,
    /** Corre el texto a la derecha (la "Sencilla" lleva una franja a la izquierda). */
    val inset: Float = 0f,
    val draw: DrawScope.(ImageBitmap?) -> Unit,
)

object GiftTemplates {
    const val W = 336f
    const val H = 192f

    private val brand = Color(0xFF0E7C66)
    private val gold = Color(0xFFE8C77A)
    private val gold2 = Color(0xFFF6D27A)

    val all: List<GiftTemplate> = listOf(
        GiftTemplate("eleg", "Elegante", "Tarjeta de regalo", gold, gold, gold, Color(0xFF141414), gold.copy(alpha = 0.8f)) { _ ->
            val u = size.width / W
            drawRect(Brush.linearGradient(listOf(Color(0xFF141414), Color(0xFF2B2B2B)), Offset.Zero, Offset(size.width, size.height)))
            drawRoundRect(gold.copy(alpha = 0.45f), Offset(7 * u, 7 * u), Size(size.width - 14 * u, size.height - 14 * u), CornerRadius(10 * u), style = Stroke(1 * u))
        },
        GiftTemplate("zen", "Spa zen", "Tarjeta de regalo", Color(0xFF0A4D40), Color(0xFF0A4D40), brand, Color.White, Color(0xFF0A4D40).copy(alpha = 0.6f)) { _ ->
            val u = size.width / W
            drawRect(Brush.linearGradient(listOf(Color(0xFFE6F4EE), Color(0xFFC9E7DB)), Offset.Zero, Offset(size.width, size.height)))
            val leaf = brand.copy(alpha = 0.13f)
            drawPath(Path().apply { moveTo(250 * u, H * u); cubicTo(260 * u, 132 * u, 290 * u, 102 * u, 340 * u, 92 * u); cubicTo(320 * u, 142 * u, 290 * u, 177 * u, 250 * u, H * u); close() }, leaf)
            drawPath(Path().apply { moveTo(292 * u, H * u); cubicTo(292 * u, 152 * u, 312 * u, 122 * u, 340 * u, 112 * u); cubicTo(335 * u, 152 * u, 315 * u, 177 * u, 292 * u, H * u); close() }, leaf)
            drawCircle(leaf, 60 * u, Offset(40 * u, 182 * u))
        },
        GiftTemplate("nav", "Navidad", "Feliz Navidad", Color.White, gold2, Color.White, Color(0xFFA31D1D), Color.White.copy(alpha = 0.75f)) { _ ->
            val u = size.width / W
            drawRect(Brush.radialGradient(listOf(Color(0xFFC62C2C), Color(0xFF8E1616)), Offset(size.width * 0.8f, 0f), size.width * 0.9f))
            for (i in 0 until 26) drawCircle(Color.White.copy(alpha = 0.18f), (1.5f + i % 3) * u, Offset(((i * 53) % 336) * u, ((i * 37) % 192) * u))
            drawRect(gold2.copy(alpha = 0.9f), Offset(0f, size.height - 5 * u), Size(size.width, 5 * u))
            drawPath(Path().apply { moveTo(300 * u, 28 * u); lineTo(312 * u, 50 * u); lineTo(288 * u, 50 * u); close() }, Color(0xFF2F8A4E))
            drawPath(Path().apply { moveTo(300 * u, 38 * u); lineTo(316 * u, 66 * u); lineTo(284 * u, 66 * u); close() }, Color(0xFF2F8A4E))
            drawRect(Color(0xFF6B3D1F), Offset(297 * u, 66 * u), Size(6 * u, 7 * u))
            drawCircle(gold2, 3 * u, Offset(300 * u, 26 * u))
        },
        GiftTemplate("nav2", "Navidad verde", "Felices fiestas", Color.White, gold2, gold2, Color(0xFF0A3A24), Color.White.copy(alpha = 0.75f)) { _ ->
            val u = size.width / W
            drawRect(Brush.linearGradient(listOf(Color(0xFF0F5132), Color(0xFF0A3A24)), Offset.Zero, Offset(size.width * 0.4f, size.height)))
            val snow = Color.White.copy(alpha = 0.22f)
            for ((x, y, r) in listOf(Triple(300f, 40f, 16f), Triple(40f, 172f, 12f), Triple(250f, 160f, 9f), Triple(200f, 26f, 7f))) {
                for (a in listOf(0f, 60f, 120f)) rotate(a, Offset(x * u, y * u)) { drawLine(snow, Offset((x - r) * u, y * u), Offset((x + r) * u, y * u), 1.4f * u) }
            }
            drawCircle(Color(0xFFC62C2C), 22 * u, Offset(320 * u, 12 * u))
            drawCircle(gold2, 5 * u, Offset(320 * u, 12 * u))
        },
        GiftTemplate("ani", "Aniversario", "¡Gracias por estos años!", Color(0xFF1D2433), Color(0xFFF26B3A), Color(0xFFF26B3A), Color.White, Color(0xFF1D2433).copy(alpha = 0.6f)) { _ ->
            val u = size.width / W
            drawRect(Color.White)
            val colors = listOf(Color(0xFFF26B3A), brand, Color(0xFFF6B93B), Color(0xFF5C6BC0))
            for (i in 0 until 34) {
                val x = ((i * 71) % 336) * u; val y = ((i * 29) % 192) * u
                rotate(i * 37f, Offset(x, y)) { drawRoundRect(colors[i % 4].copy(alpha = 0.55f), Offset(x, y), Size(6 * u, 3 * u), CornerRadius(1 * u)) }
            }
        },
        GiftTemplate("rosa", "Rosa (madres · amor)", "Con cariño para ti", Color(0xFF7A1F3D), Color(0xFF7A1F3D), Color(0xFFC2416B), Color.White, Color(0xFF7A1F3D).copy(alpha = 0.6f)) { _ ->
            val u = size.width / W
            drawRect(Brush.linearGradient(listOf(Color(0xFFFDE7EE), Color(0xFFF9C9D8)), Offset.Zero, Offset(size.width, size.height)))
            val c = Color(0xFFC2416B).copy(alpha = 0.14f)
            drawPath(Path().apply {
                moveTo(300 * u, 178 * u)
                cubicTo(270 * u, 158 * u, 255 * u, 143 * u, 255 * u, 126 * u)
                cubicTo(255 * u, 108 * u, 280 * u, 104 * u, 290 * u, 120 * u)
                cubicTo(300 * u, 104 * u, 325 * u, 108 * u, 325 * u, 126 * u)
                cubicTo(325 * u, 143 * u, 310 * u, 158 * u, 300 * u, 178 * u); close()
            }, c)
            drawCircle(c, 40 * u, Offset(30 * u, 30 * u))
        },
        GiftTemplate("min", "Sencilla", "Tarjeta de regalo", Color(0xFF13201C), brand, brand, Color.White, Color(0xFF13201C).copy(alpha = 0.5f), inset = 10f) { _ ->
            val u = size.width / W
            drawRect(Color.White)
            drawRect(brand, Offset.Zero, Size(10 * u, size.height))
        },
        GiftTemplate("custom", "Tu propio fondo", "Tarjeta de regalo", Color.White, Color.White, Color.White, Color(0xFF13201C), Color.White.copy(alpha = 0.8f)) { img ->
            if (img == null) drawRect(Color(0xFF3A4440)) else {
                // La imagen cubre la tarjeta (se recorta lo que sobra), con un velo para que se lea el texto.
                val scale = maxOf(size.width / img.width, size.height / img.height)
                val w = (size.width / scale).toInt().coerceAtMost(img.width); val h = (size.height / scale).toInt().coerceAtMost(img.height)
                drawImage(img, IntOffset((img.width - w) / 2, (img.height - h) / 2), IntSize(w, h), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()))
            }
            drawRect(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Black.copy(alpha = 0.15f))))
        },
    )

    fun of(id: String) = all.firstOrNull { it.id == id } ?: all[1]

    /** El fondo como imagen de [w] × [h] píxeles (para la hoja PDF). */
    fun render(t: GiftTemplate, w: Int, h: Int, background: ImageBitmap?): ImageBitmap {
        val img = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(w.toFloat(), h.toFloat())) { t.draw(this, background) }
        return img
    }
}
