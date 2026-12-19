package com.vitrinapos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/** Botones con el mouse encima, en modo claro (el texto no debe verse sombreado). */
class HoverShots {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun capturas() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        for ((name, at) in listOf("chip" to Offset(170f, 40f), "texto" to Offset(110f, 120f), "boton" to Offset(110f, 200f))) {
            ImageComposeScene(420 * 2, 260 * 2, Density(2f)) {
                com.vitrinapos.ui.theme.VitrinaTheme(false) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                com.vitrinapos.ui.components.FlatFilterChip(selected = true, onClick = {}, label = { Text("Clientes · 2") }, shape = RoundedCornerShape(10.dp))
                                com.vitrinapos.ui.components.FlatFilterChip(selected = false, onClick = {}, label = { Text("Paquetes · 3") }, shape = RoundedCornerShape(10.dp))
                                com.vitrinapos.ui.components.FlatFilterChip(selected = false, onClick = {}, label = { Text("Terapeutas") }, shape = RoundedCornerShape(10.dp))
                            }
                            TextButton(onClick = {}) { Text("Ver todos los clientes") }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { OutlinedButton(onClick = {}) { Text("Exportar productos") }; Button(onClick = {}) { Text("Guardar") } }
                        }
                    }
                }
            }.use { sc ->
                sc.render(0)
                sc.sendPointerEvent(PointerEventType.Enter, at * 2f)
                sc.sendPointerEvent(PointerEventType.Move, at * 2f)
                var t = 0L
                repeat(20) { sc.render(t).close(); t += 50_000_000L; Thread.sleep(20) }
                File(dir, "hover-$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}
