package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.ImportField
import com.vitrinapos.data.ImportPrep
import com.vitrinapos.data.NameCase
import com.vitrinapos.data.OtherPrograms
import com.vitrinapos.data.PasteTable
import com.vitrinapos.data.PdfTable
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import com.vitrinapos.ui.components.TouchLazyColumn

// ================= Importar: cómo traer los productos (archivo, pegar, PDF) y "¿Qué es cada columna?" =================

/** Texto con **negritas**. */
internal fun boldText(s: String, color: Color? = null): AnnotatedString = buildAnnotatedString {
    s.split("**").forEachIndexed { i, part -> if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = color ?: Color.Unspecified)) { append(part) } else append(part) }
}

/** "1,245" */
internal fun miles(n: Int): String = "%,d".format(java.util.Locale.US, n)

/** "4", "4 y 21", "4, 9 y 21". */
internal fun andList(items: List<String>): String = when (items.size) { 0 -> ""; 1 -> items[0]; else -> items.dropLast(1).joinToString(", ") + " y " + items.last() }

private val Pink = Color(0xFFF6E3F3)
private val PinkInk = Color(0xFFD03A3A)
private val Blue = Color(0xFFE2EEFB)
private val BlueInk = Color(0xFF3A6FB0)

/** Paso 1: las formas de traer los productos y, abajo o al lado, lo demás (exportar, plantilla, deshacer). */
@Composable
internal fun ImportHome(wide: Boolean, onFile: () -> Unit, onPaste: () -> Unit, onScan: (() -> Unit)?, onGuide: () -> Unit, extras: @Composable () -> Unit) {
    val options: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ImportOption(Icons.Rounded.Description, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, "Desde un archivo",
                "Excel (nuevo o viejo), CSV o PDF del reporte de inventario", onFile, chips = listOf(".xlsx", ".xls", ".csv", ".pdf"), tag = "imp-archivo")
            ImportOption(Icons.Rounded.ContentPaste, Blue, BlueInk, "Pegar desde Excel", "Copia las filas en el otro programa o en Excel y pégalas aquí", onPaste, tag = "imp-pegar")
            if (onScan != null) ImportOption(Icons.Rounded.PhotoCamera, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.tertiary, "Escanear y crear",
                "Pasa el lector por tus productos, uno por uno", onScan, tag = "imp-escanear")
            ImportOption(Icons.Rounded.QuestionMark, Pink, PinkInk, "¿Vienes de otro programa?", "Cómo sacar tus productos de él, paso a paso", onGuide, dashed = true, tag = "imp-guia")
        }
    }
    if (wide) Row(Modifier.fillMaxSize().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1.15f).touchVerticalScroll(rememberScrollState())) { options() }
        Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { extras() }
    } else Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        options()
        Spacer(Modifier.height(4.dp))
        extras()
    }
}

@Composable
private fun ImportOption(icon: ImageVector, bg: Color, ink: Color, title: String, sub: String, onClick: () -> Unit, chips: List<String> = emptyList(), dashed: Boolean = false, tag: String = "") {
    val line = AppTheme.extra.line
    val dash = MaterialTheme.colorScheme.outline
    val shape = RoundedCornerShape(16.dp)
    Surface(
        onClick = onClick, shape = shape, color = MaterialTheme.colorScheme.surface,
        border = if (dashed) null else BorderStroke(1.dp, line),
        modifier = Modifier.fillMaxWidth().testTag(tag).then(if (dashed) Modifier.drawBehind {
            drawRoundRect(dash, style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))), cornerRadius = CornerRadius(16.dp.toPx()))
        } else Modifier),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(RoundedCornerShape(12.dp)).background(bg), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = ink, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(sub, fontSize = 13.5.sp, color = AppTheme.extra.muted, lineHeight = 18.sp)
                if (chips.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    chips.forEach { c ->
                        Text(c, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.extra.muted,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
            }
        }
    }
}

/** Una nota verde ("✓ Entendí…") o amarilla (lo que hay que mirar). */
@Composable
internal fun ImportNote(text: AnnotatedString, ok: Boolean, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    Text(text, fontSize = 14.sp, fontWeight = if (ok) FontWeight.Bold else FontWeight.Normal, lineHeight = 19.sp,
        color = if (ok) ex.ok else (if (ex.isDark) ex.warn else Color(0xFF8A5A00)),
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (ok) ex.okSoft else ex.warnSoft).padding(horizontal = 14.dp, vertical = 11.dp))
}

@Composable
internal fun ImportNote(text: String, ok: Boolean, modifier: Modifier = Modifier) = ImportNote(AnnotatedString(text), ok, modifier)

@Composable
private fun BigButton(text: String, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxWidth().height(54.dp)) {
        Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

// ---------- Pegar desde Excel ----------

/** La caja grande para pegar: cuenta filas y columnas al instante. */
@Composable
internal fun PasteStep(text: String, onText: (String) -> Unit, parsed: PasteTable.Parsed?, wide: Boolean, onNext: () -> Unit) {
    val ex = AppTheme.extra
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(Modifier.fillMaxSize().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val primary = MaterialTheme.colorScheme.primary
        Box(
            Modifier.fillMaxWidth().weight(1f).heightIn(min = 180.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface).drawBehind {
                drawRoundRect(primary.copy(alpha = 0.45f), style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))), cornerRadius = CornerRadius(14.dp.toPx()))
            }.padding(16.dp),
        ) {
            BasicTextField(
                text, onText, textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(primary), visualTransformation = TabColumns,
                modifier = Modifier.fillMaxSize().testTag("pegar-caja"),
            )
            if (text.isEmpty()) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (wide) "Pega aquí las filas (Ctrl+V)" else "Toca aquí y mantén para pegar", color = ex.muted, fontSize = 15.sp)
                Text("Con títulos o sin ellos: Vitrina lo nota", color = ex.muted, fontSize = 12.5.sp, modifier = Modifier.padding(top = 4.dp))
                OutlinedButton(onClick = { clipboard.getText()?.text?.let(onText) }, shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 12.dp)) {
                    Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Pegar lo copiado")
                }
            }
        }
        val p = parsed
        when {
            text.isBlank() -> {}
            p == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            p.dataRows <= 0 -> ImportNote("No entendí filas en lo pegado. Copia las filas de la tabla (con sus columnas) y pégalas de nuevo.", ok = false)
            else -> ImportNote("✓ Entendí ${miles(p.dataRows)} ${if (p.dataRows == 1) "fila" else "filas"} y ${p.columns} ${if (p.columns == 1) "columna" else "columnas"}" +
                if (p.header) " · la primera fila son los títulos" else "", ok = true, modifier = Modifier.testTag("pegar-entendi"))
        }
        BigButton("Seguir", enabled = (p?.dataRows ?: 0) > 0, onClick = onNext)
    }
}

/**
 * Lo pegado de Excel trae tabuladores (que no se ven): se muestran como columnas alineadas, igual que en Excel.
 * Solo cambia cómo se ve; el texto sigue igual.
 */
private object TabColumns : androidx.compose.ui.text.input.VisualTransformation {
    override fun filter(text: AnnotatedString): androidx.compose.ui.text.input.TransformedText {
        val t = text.text
        if (!t.contains('\t')) return androidx.compose.ui.text.input.TransformedText(text, androidx.compose.ui.text.input.OffsetMapping.Identity)
        val lines = t.split('\n')
        // El ancho de cada columna (las primeras 300 filas; hasta 30 letras).
        val widths = ArrayList<Int>()
        for (l in lines.take(300)) l.split('\t').forEachIndexed { i, f -> val w = minOf(f.length, 30); if (i >= widths.size) widths += w else if (w > widths[i]) widths[i] = w }
        val out = StringBuilder(t.length + t.length / 2)
        val toOut = IntArray(t.length + 1)
        var col = 0; var lineStart = 0
        for (i in t.indices) {
            toOut[i] = out.length
            when (val c = t[i]) {
                '\t' -> {
                    val target = (0..col).sumOf { (widths.getOrElse(it) { 0 }) + 3 }
                    val pad = maxOf(2, target - (out.length - lineStart))
                    repeat(pad) { out.append(' ') }
                    col++
                }
                '\n' -> { out.append(c); col = 0; lineStart = out.length }
                else -> out.append(c)
            }
        }
        toOut[t.length] = out.length
        val toIn = IntArray(out.length + 1)
        var k = 0
        for (o in 0..out.length) { while (k < t.length && toOut[k + 1] <= o) k++; toIn[o] = if (toOut[k] == o || k >= t.length) k else k + 1 }
        return androidx.compose.ui.text.input.TransformedText(AnnotatedString(out.toString()), object : androidx.compose.ui.text.input.OffsetMapping {
            override fun originalToTransformed(offset: Int) = toOut[offset.coerceIn(0, t.length)]
            override fun transformedToOriginal(offset: Int) = toIn[offset.coerceIn(0, out.length)].coerceIn(0, t.length)
        })
    }
}

// ---------- PDF ----------

/** Lo que salió del PDF. [error]: no se pudo leer (contraseña, no es PDF). */
class PdfState(val name: String, val table: PdfTable.Result? = null, val error: String? = null)

@Composable
internal fun PdfStep(st: PdfState?, onNext: () -> Unit, onOther: () -> Unit, onPaste: () -> Unit) {
    val ex = AppTheme.extra
    Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val t = st?.table
        when {
            st == null || (t == null && st.error == null) -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("Leyendo el PDF…", color = ex.muted)
            }
            st.error != null -> {
                ImportNote(st.error, ok = false)
                OtherWays(onOther, onPaste)
            }
            t == null -> {}
            t.textChars == 0 -> {
                ImportNote("Este PDF es una imagen; pídele al programa que lo guarde como PDF de texto o expórtalo a Excel.", ok = false, modifier = Modifier.testTag("pdf-imagen"))
                OtherWays(onOther, onPaste)
            }
            t.dataRows <= 0 -> {
                ImportNote("No encontré una tabla de productos en este PDF. Prueba exportarlo a Excel, o copia la lista y usa Pegar desde Excel.", ok = false)
                OtherWays(onOther, onPaste)
            }
            else -> {
                val pages = t.tablePages.coerceAtLeast(1)
                ImportNote("✓ Encontré una tabla de ${miles(t.dataRows)} ${if (t.dataRows == 1) "producto" else "productos"} en ${miles(pages)} ${if (pages == 1) "página" else "páginas"}", ok = true,
                    modifier = Modifier.testTag("pdf-encontre"))
                if (t.bad.isNotEmpty()) {
                    val bp = t.badPages
                    ImportNote("${miles(t.bad.size)} ${if (t.bad.size == 1) "fila no se entendió bien" else "filas no se entendieron bien"} (en ${if (bp.size == 1) "la página" else "las páginas"} " +
                        andList(bp.map { it.toString() }) + "). Las verás marcadas en \"Revisar y corregir\".", ok = false, modifier = Modifier.testTag("pdf-malas"))
                }
                PreviewTable(t.rows.take(if (t.header) 6 else 5), t.header)
                BigButton("Seguir", onClick = onNext)
            }
        }
    }
}

@Composable
private fun OtherWays(onOther: () -> Unit, onPaste: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onOther, shape = RoundedCornerShape(12.dp)) { Text("Elegir otro archivo") }
        OutlinedButton(onClick = onPaste, shape = RoundedCornerShape(12.dp)) { Text("Pegar desde Excel") }
    }
}

/** Las primeras filas, para ver que se leyó bien. */
@Composable
private fun PreviewTable(rows: List<List<String>>, header: Boolean) {
    if (rows.isEmpty()) return
    val ex = AppTheme.extra
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
        Column(Modifier.fillMaxWidth().touchHorizontalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
            rows.forEachIndexed { i, r ->
                Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    r.forEachIndexed { c, v ->
                        Text(v, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            fontWeight = if (header && i == 0) FontWeight.Bold else FontWeight.Normal, color = if (header && i == 0) ex.muted else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.width(if (c == 1) 190.dp else 92.dp))
                    }
                }
            }
            Text("…", color = ex.muted, modifier = Modifier.padding(horizontal = 12.dp))
        }
    }
}

// ---------- ¿Vienes de otro programa? ----------

@Composable
internal fun ImportGuideStep(support: String, onFile: () -> Unit, onPaste: () -> Unit, onWrite: () -> Unit) {
    val ex = AppTheme.extra
    var chosen by remember { mutableStateOf(OtherPrograms.list.last()) }
    Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Elige tu programa", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OtherPrograms.list.forEach { p ->
                        val on = p === chosen
                        Surface(onClick = { chosen = p }, shape = RoundedCornerShape(50), color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            border = if (on) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null) {
                            Text(p.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else ex.muted,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                        }
                    }
                }
                chosen.steps.forEachIndexed { i, s ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                            Text("${i + 1}", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(boldText(s.text), fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f).padding(top = 2.dp))
                    }
                    s.image?.let { img ->
                        // Las fotos del programa (cuando las haya): un recuadro gris con el nombre mientras tanto.
                        Box(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                            Text(img, color = ex.muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        val warnInk = if (ex.isDark) ex.warn else Color(0xFF8A5A00)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(boldText(OtherPrograms.FALLBACK), color = warnInk, fontSize = 14.sp, lineHeight = 19.sp)
            if (support.isNotBlank()) OutlinedButton(onClick = onWrite, shape = RoundedCornerShape(12.dp), border = BorderStroke(1.dp, warnInk.copy(alpha = 0.5f))) {
                Text("Escríbenos por WhatsApp", color = warnInk, fontWeight = FontWeight.Bold)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val pad = PaddingValues(horizontal = 8.dp)
            Button(onClick = onFile, shape = RoundedCornerShape(14.dp), contentPadding = pad, modifier = Modifier.weight(1f).height(50.dp)) { Text("Desde un archivo", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
            OutlinedButton(onClick = onPaste, shape = RoundedCornerShape(14.dp), contentPadding = pad, modifier = Modifier.weight(1f).height(50.dp)) { Text("Pegar desde Excel", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false) }
        }
    }
}

// ---------- ¿Qué es cada columna? ----------

/**
 * Paso 2: cada columna del archivo, un ejemplo y qué es en Vitrina. Verde: se reconoció por el título; amarillo
 * ("¿ITBIS?"): se adivinó por lo que trae; gris: no se importa. Abajo, cómo vienen los precios y los nombres.
 */
@Composable
internal fun ColumnsStep(
    rows: List<List<String>>, header: Boolean, onHeader: (Boolean) -> Unit,
    map: List<ImportField?>, sure: List<Boolean>, onPick: (Int, ImportField?) -> Unit,
    opts: ImportPrep.Options, onOpts: (ImportPrep.Options) -> Unit, showTax: Boolean, showUpper: Boolean, wide: Boolean,
    /** "Los pesables se venden por: Libra · Kilo" (con la columna "Se vende por peso" o nombres que parecen por peso). */
    showWeight: Boolean = false, onNext: () -> Unit,
) {
    val ex = AppTheme.extra
    val hasName = ImportField.NAME in map || ImportField.CODE in map
    Column(Modifier.fillMaxSize().padding(bottom = 12.dp)) {
        Text("¿Qué es cada columna?", fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(3) { i -> Box(Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(50)).background(if (i < 2) MaterialTheme.colorScheme.primary else ex.line)) }
        }
        val titles: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(header, onHeader, modifier = Modifier.testTag("col-titulos"))
                Text("La primera fila son los títulos", fontSize = 13.sp, color = ex.muted)
            }
        }
        if (wide) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Text("Paso 2 de 3 · después: Revisar y corregir", fontSize = 13.5.sp, color = ex.muted, modifier = Modifier.weight(1f))
            titles()
        } else {
            Text("Paso 2 de 3 · después: Revisar y corregir", fontSize = 13.5.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
            titles()
        }
        val data = rows.drop(if (header) 1 else 0)
        Surface(Modifier.fillMaxWidth().weight(1f, fill = false).padding(top = 8.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, ex.line)) {
            TouchLazyColumn(contentPadding = PaddingValues(bottom = 4.dp)) {
                item {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("En tu archivo", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.weight(1f))
                        Text("Ejemplo", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.weight(if (wide) 1.5f else 0.9f))
                        Text("En Vitrina", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.width(if (wide) 220.dp else 150.dp))
                    }
                }
                items(map.size) { c ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(ex.line))
                    val title = if (header) rows[0].getOrNull(c).orEmpty().ifBlank { "Col. ${c + 1}" } else "Col. ${c + 1}"
                    var sample = data.asSequence().map { it.getOrNull(c).orEmpty() }.firstOrNull { it.isNotBlank() }.orEmpty()
                    if (opts.normalNames && (map[c] == ImportField.NAME || map[c] == ImportField.CATEGORY)) sample = NameCase.normal(sample)
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 6.dp))
                        Text(sample.ifBlank { "(vacía)" }, fontSize = 13.5.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(if (wide) 1.5f else 0.9f).padding(end = 6.dp))
                        FieldChip(map[c], sure.getOrElse(c) { false }, Modifier.width(if (wide) 220.dp else 150.dp), "col-$c") { onPick(c, it) }
                    }
                }
            }
        }
        if (!hasName) Text("Elige qué columna es el nombre o el código.", color = ex.warn, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        if (showWeight) WeightUnitChoice(opts.weightUnit, wide) { onOpts(opts.copy(weightUnit = it)) }
        if (showTax || showUpper) Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showTax) OptionMenu(
                if (opts.pricesIncludeTax) "Los precios incluyen ITBIS" else "Los precios no incluyen ITBIS", on = true,
                choices = listOf("Los precios incluyen ITBIS" to true, "Los precios no incluyen ITBIS" to false), Modifier.weight(1f), "op-itbis",
            ) { onOpts(opts.copy(pricesIncludeTax = it)) }
            if (showUpper) OptionMenu(
                (if (opts.normalNames) "✓ " else "") + "Nombres en MAYÚSCULAS → Normal", on = opts.normalNames,
                choices = listOf("Pasar a letra normal (Arroz Selecto 5 lb)" to true, "Dejar los nombres como vienen" to false), Modifier.weight(1f), "op-nombres",
            ) { onOpts(opts.copy(normalNames = it)) }
        }
        BigButton("Seguir a Revisar y corregir", enabled = hasName, modifier = Modifier.padding(top = 12.dp).testTag("col-seguir"), onClick = onNext)
    }
}

/**
 * "Los pesables se venden por: [Libra] [Kilo]": la unidad de los marcados "se vende por peso" que no la dicen. Debajo,
 * cómo se guardan las unidades del archivo ("LIBRA", "Lbs" → libra; "KILOS" → kilo).
 */
@Composable
private fun WeightUnitChoice(unit: String, wide: Boolean, onUnit: (String) -> Unit) {
    val ex = AppTheme.extra
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        // En el celular, el título arriba y los dos botones debajo.
        if (!wide) Text("Los pesables se venden por:", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ex.muted, modifier = Modifier.padding(bottom = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (wide) Text("Los pesables se venden por:", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ex.muted)
            for ((code, label) in listOf("lb" to "Libra", "kg" to "Kilo")) {
                val on = (if (unit == "kg") "kg" else "lb") == code
                Surface(onClick = { onUnit(code) }, shape = RoundedCornerShape(99.dp),
                    color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.5.dp, if (on) MaterialTheme.colorScheme.primary else ex.line), modifier = Modifier.testTag("peso-$code")) {
                    Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp))
                }
            }
        }
        Text(boldText("\"LIBRA\", \"Lbs\" se guardan como **libra**; \"KILOS\" como **kilo**."), fontSize = 12.5.sp, color = ex.muted, lineHeight = 17.sp,
            modifier = Modifier.padding(top = 6.dp))
    }
}

/** El botón de lo que es la columna en Vitrina, con su lista. */
@Composable
private fun FieldChip(field: ImportField?, sure: Boolean, modifier: Modifier, tag: String, onPick: (ImportField?) -> Unit) {
    val ex = AppTheme.extra
    var open by remember { mutableStateOf(false) }
    val (bg, border, ink) = when {
        field == null || field == ImportField.IGNORE -> Triple(MaterialTheme.colorScheme.surfaceVariant, ex.line, ex.muted)
        sure -> Triple(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primary)
        else -> Triple(ex.warnSoft, ex.warn, ex.warn)
    }
    val label = when {
        field == null || field == ImportField.IGNORE -> "No importar"
        sure -> field.label
        else -> "¿${field.label}?"
    }
    Box(modifier) {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(10.dp), color = bg, border = BorderStroke(1.5.dp, border), modifier = Modifier.fillMaxWidth().testTag(tag)) {
            Row(Modifier.padding(start = 10.dp, end = 4.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Rounded.ArrowDropDown, null, tint = ink, modifier = Modifier.size(20.dp))
            }
        }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text("No importar", color = ex.muted) }, { open = false; onPick(null) })
            ImportField.entries.filter { it != ImportField.IGNORE }.forEach { f ->
                DropdownMenuItem({ Text(f.label, fontWeight = if (f == field) FontWeight.Bold else FontWeight.Normal) }, { open = false; onPick(f) },
                    trailingIcon = if (f == field) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null)
            }
        }
    }
}

@Composable
private fun <T> OptionMenu(label: String, on: Boolean, choices: List<Pair<String, T>>, modifier: Modifier, tag: String, onPick: (T) -> Unit) {
    val ex = AppTheme.extra
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(12.dp), color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.5.dp, if (on) MaterialTheme.colorScheme.primary else ex.line), modifier = Modifier.fillMaxWidth().testTag(tag)) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Text(label, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, textAlign = TextAlign.Center, color = if (on) MaterialTheme.colorScheme.primary else ex.muted, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Rounded.ArrowDropDown, null, tint = if (on) MaterialTheme.colorScheme.primary else ex.muted)
            }
        }
        DropdownMenu(open, { open = false }) {
            choices.forEach { (t, v) -> DropdownMenuItem({ Text(t) }, { open = false; onPick(v) }) }
        }
    }
}
