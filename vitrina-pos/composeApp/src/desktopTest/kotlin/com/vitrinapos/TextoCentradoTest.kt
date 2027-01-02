package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vitrinapos.ui.theme.VitrinaTheme
import kotlin.test.Test
import kotlin.test.assertTrue

/** El texto queda al centro (no abajo) en los círculos con número, las etiquetas, las filas y las tarjetas chicas, con el tema de la app. */
@OptIn(ExperimentalTestApi::class, androidx.compose.ui.text.ExperimentalTextApi::class)
class TextoCentradoTest {
    @Test
    fun elTextoQuedaAlCentro() {
        val variants = linkedMapOf<String, (TextStyle) -> TextStyle>("tema" to { it })
        val fonts = listOf("Default" to FontFamily.Default)
        for ((fname, fam) in fonts) for ((vname, f) in variants) runDesktopComposeUiTest(width = 600, height = 300) {
            setContent {
                VitrinaTheme(dark = false) {
                    CompositionLocalProvider(LocalTextStyle provides f(LocalTextStyle.current).copy(fontFamily = fam)) {
                        Row(Modifier.background(Color.White).padding(20.dp), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(26.dp).clip(CircleShape).background(Color(0xFFFFE0D0)).testTag("circulo"), contentAlignment = Alignment.Center) {
                                Text("5", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                            }
                            Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFFE0F0E8)).testTag("pill")) {
                                Text("NUEVO", Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall.let { s -> f(s).copy(fontFamily = fam) }, color = Color.Black)
                            }
                            Box(Modifier.size(width = 140.dp, height = 42.dp).background(Color(0xFFEEEEEE)).testTag("fila"), contentAlignment = Alignment.Center) {
                                Text("HAY AHORA 12", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                            }
                            Box(Modifier.background(Color(0xFFDDEEFF)).testTag("caja")) {
                                Text("CAJA 345", Modifier.padding(horizontal = 10.dp, vertical = 8.dp), fontSize = 12.sp, color = Color.Black)
                            }
                        }
                    }
                }
            }
            waitForIdle()
            val bmp = onRoot().captureToImage().asSkiaBitmap()
            val line = StringBuilder("$fname / $vname:")
            for (tag in listOf("circulo", "pill", "fila", "caja")) {
                val b = onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                val x0 = b.left.toInt() + 2; val x1 = b.right.toInt() - 2; val y0 = b.top.toInt(); val y1 = b.bottom.toInt()
                var top = -1; var bot = -1
                for (y in y0 until y1) for (x in x0 until x1) {
                    val c = bmp.getColor(x, y); val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val bl = c and 0xFF
                    if (r < 90 && g < 90 && bl < 90) { if (top < 0) top = y; bot = y }
                }
                val above = top - y0; val below = y1 - 1 - bot
                line.append("  $tag h=${y1 - y0} arriba=$above abajo=$below desvío=${(above - below) / 2.0}")
                // A lo más 1 píxel del centro (antes del arreglo: 2.5 en el círculo y 4 en la tarjeta chica).
                assertTrue(kotlin.math.abs(above - below) <= 2, "$tag: el texto no queda al centro (arriba $above, abajo $below)")
            }
            println("CENTRADO " + line)
        }
    }
}
