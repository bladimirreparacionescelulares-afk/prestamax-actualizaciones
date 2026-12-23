package com.vitrinapos.ui.components

import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.fmtQty
import com.vitrinapos.data.parseQty
import com.vitrinapos.db.Client
import com.vitrinapos.db.Product
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.typingField
import com.vitrinapos.ui.theme.CategoryPalette
import kotlinx.coroutines.withContext
import java.io.File

// ---------- Imágenes ----------

/**
 * Caché de imágenes decodificadas para que el catálogo se desplace suave. Se limita por memoria (2.7e), no por cantidad:
 * 120 fotos grandes podían pasar de 100 MB en un celular sencillo. Se van las que hace más tiempo no se ven.
 */
object ImageCache {
    var maxBytes = 32L * 1024 * 1024
    private var bytes = 0L
    private val map = LinkedHashMap<String, ImageBitmap>(64, 0.75f, true)

    private fun sizeOf(b: ImageBitmap) = b.width.toLong() * b.height * 4

    fun get(key: String): ImageBitmap? = synchronized(map) { map[key] }
    fun put(key: String, bmp: ImageBitmap) = synchronized(map) {
        map.put(key, bmp)?.let { bytes -= sizeOf(it) }
        bytes += sizeOf(bmp)
        val it = map.entries.iterator()
        while (bytes > maxBytes && map.size > 1 && it.hasNext()) {
            val e = it.next()
            if (e.key == key) continue
            bytes -= sizeOf(e.value); it.remove()
        }
    }
    fun clear() = synchronized(map) { map.clear(); bytes = 0 }
    fun usedBytes() = synchronized(map) { bytes }
    fun count() = synchronized(map) { map.size }
}

@Composable
fun rememberImage(file: File?, maxSide: Int = 480): ImageBitmap? {
    val app = LocalAppState.current
    val key = file?.let { "${it.path}:${it.lastModified()}:$maxSide" }
    return produceState(key?.let { ImageCache.get(it) }, key) {
        if (file == null || key == null) { value = null; return@produceState }
        ImageCache.get(key)?.let { value = it; return@produceState }
        value = withContext(app.platform.io) {
            app.platform.decodeImage(file, maxSide)?.also { ImageCache.put(key, it) }
        }
    }.value
}

fun colorFor(text: String): Color = Color(CategoryPalette[(text.hashCode() and 0x7fffffff) % CategoryPalette.size])

fun initials(text: String): String =
    text.split(' ', '-').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "?" }

/** Foto del producto, o un fondo de color con las iniciales si no tiene foto. */
@Composable
fun ProductImage(
    imageName: String?,
    title: String,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    maxSide: Int = 480,
    textSize: Int = 20,
) {
    val app = LocalAppState.current
    val bmp = rememberImage(app.repo.imageFile(imageName), maxSide)
    Box(modifier.clip(shape), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(bmp, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            val c = colorFor(title)
            // En oscuro (2.5): fondo gris parejo y las iniciales en un tono suave de su color, sin bloques de color fuerte.
            val dark = AppTheme.extra.isDark
            Box(
                Modifier.fillMaxSize().then(
                    if (dark) Modifier.background(Color(0xFF262A29))
                    else Modifier.background(Brush.linearGradient(listOf(c.copy(alpha = 0.18f), c.copy(alpha = 0.38f)))),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Text(initials(title), color = if (dark) Color(c.red * 0.55f + 0.45f, c.green * 0.55f + 0.45f, c.blue * 0.55f + 0.45f) else c,
                    fontWeight = FontWeight.Bold, fontSize = textSize.sp)
            }
        }
    }
}

// ---------- Estructura de pantalla ----------

@Composable
fun ScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    /** El botón (?) que abre la Guía de uso en la sección de esta pantalla (si tiene una: ui/HelpLinks.kt). */
    help: Boolean = true,
    actions: @Composable RowScope.() -> Unit = NoHeaderActions,
) {
    // En el celular, el (?) sale solo si la pantalla no tiene otros botones arriba: así no se corta el título.
    var widthPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val roomy = with(androidx.compose.ui.platform.LocalDensity.current) { widthPx.toDp() } >= 600.dp
    Row(
        Modifier.fillMaxWidth().onSizeChanged { widthPx = it.width }
            .padding(start = if (onBack != null) 6.dp else 18.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
            Spacer(Modifier.width(2.dp))
        }
        Column(Modifier.weight(1f)) {
            if (subtitle != null && onBack == null) {
                Text(subtitle, style = MaterialTheme.typography.labelMedium, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // En el celular, con botones arriba, el título se achica un poco antes de cortarse ("Editar producto").
            val ts = MaterialTheme.typography.titleLarge
            FitText(title, ts.fontSize, Modifier.fillMaxWidth(), minSize = 17.sp, baseStyle = ts)
            if (subtitle != null && onBack != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (help && (roomy || actions === NoHeaderActions)) com.vitrinapos.ui.HelpButton()
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/**
 * Un texto de una línea que se achica (hasta [minSize]) para caber completo en su ancho: para cifras en columnas
 * angostas ("RD$10,000.00" en el celular), que no se corten ni salten de línea. Con [group] (los textos de las columnas
 * vecinas, del mismo ancho), todas salen del mismo tamaño: el que le sirve al más largo.
 */
@Composable
fun FitText(
    text: String, fontSize: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier, fontWeight: FontWeight? = null,
    color: Color = Color.Unspecified, minSize: androidx.compose.ui.unit.TextUnit = 10.sp, group: List<String> = emptyList(),
    /** El estilo de base (por ejemplo, el del título); sin decir nada, el del texto que lo rodea. */
    baseStyle: TextStyle? = null,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val style = (baseStyle ?: androidx.compose.material3.LocalTextStyle.current).merge(TextStyle(fontWeight = fontWeight))
        val max = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
        val size = remember(text, group, max, fontSize, style) {
            val all = (group + text).distinct()
            fun fits(sp: Float) = all.all { measurer.measure(it, style.copy(fontSize = sp.sp), maxLines = 1, softWrap = false).size.width <= max }
            var sp = fontSize.value
            while (sp > minSize.value && !fits(sp)) sp -= 0.5f
            sp.sp
        }
        Text(text, style = style, fontSize = size, color = color, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** Sin botones arriba (lo que ScreenHeader usa para saber si cabe el botón de ayuda en el celular). */
internal val NoHeaderActions: @Composable RowScope.() -> Unit = {}

@Composable
fun SquareIconButton(icon: ImageVector, description: String, primary: Boolean = false, onClick: () -> Unit) {
    val ex = AppTheme.extra
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (primary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        border = if (primary) null else BorderStroke(1.dp, ex.line),
        modifier = Modifier.size(42.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, description, Modifier.size(21.dp)) }
    }
}

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(14.dp),
    color: Color = MaterialTheme.colorScheme.surface,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val border = BorderStroke(1.dp, formLine())
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, shape = shape, color = color, border = border) {
            Column(Modifier.padding(padding), content = content)
        }
    } else {
        Surface(modifier = modifier, shape = shape, color = color, border = border) {
            Column(Modifier.padding(padding), content = content)
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) {
            Text(
                action,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onAction).padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
fun Pill(text: String, color: Color, background: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(background).padding(horizontal = 8.dp, vertical = 3.dp),
        color = color,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
    )
}

/** Etiqueta del ITBIS de una línea o producto: "18%" verde, "16%" ámbar, "Exento" gris. */
@Composable
fun ItbisPill(rate: Double, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    when {
        rate <= 0 -> Pill("Exento", ex.muted, ex.line, modifier)
        rate == com.vitrinapos.data.Itbis.REDUCED -> Pill(com.vitrinapos.data.Itbis.short(rate), ex.warn, ex.warnSoft, modifier)
        else -> Pill(com.vitrinapos.data.Itbis.short(rate), ex.ok, ex.okSoft, modifier)
    }
}

/** Azul de los avisos que explican algo (no es un error ni una alerta). */
@Composable
fun infoColors(): Pair<Color, Color> =
    if (AppTheme.extra.isDark) Color(0xFF9CC3F5) to Color(0xFF1B2A3C) else Color(0xFF1F5FA8) to Color(0xFFE7F0FB)

/** Aviso azul con un texto corto. */
@Composable
fun InfoNote(text: String, modifier: Modifier = Modifier) {
    val (fg, bg) = infoColors()
    Text(
        text, modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg).padding(horizontal = 14.dp, vertical = 10.dp),
        color = fg, fontSize = 13.sp, lineHeight = 18.sp,
    )
}

@Composable
fun StockPill(p: Product, modifier: Modifier = Modifier) {
    if (p.trackStock != 1L) return
    val ex = AppTheme.extra
    val unit = if (p.unit == "und") "und" else p.unit
    when {
        p.stock <= 0 -> Pill("Agotado", ex.danger, ex.dangerSoft, modifier)
        p.stock <= p.minStock -> Pill("${p.stock.fmtQty()} $unit", ex.warn, ex.warnSoft, modifier)
        else -> Pill("${p.stock.fmtQty()} $unit", ex.ok, ex.okSoft, modifier)
    }
}

@Composable
fun Avatar(name: String, size: Dp = 40.dp, square: Boolean = false, solid: Boolean = false) {
    val c = colorFor(name)
    Box(
        Modifier.size(size).clip(if (square) RoundedCornerShape(12.dp) else CircleShape).background(if (solid) c else c.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials(name), color = if (solid) Color.White else c, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.34f).sp)
    }
}

/** Foto de la persona (usuario/empleado), o sus iniciales si no tiene. */
@Composable
fun UserAvatar(name: String, photo: String?, size: Dp = 40.dp, solid: Boolean = false) {
    val app = LocalAppState.current
    val bmp = rememberImage(app.repo.imageFile(photo), (size.value * 3).toInt().coerceAtLeast(120))
    if (bmp == null) Avatar(name, size, solid = solid)
    else Image(bmp, contentDescription = name, contentScale = ContentScale.Crop, modifier = Modifier.size(size).clip(CircleShape))
}

/** Colores del logo de Vitrina POS. */
val BrandGreen = Color(0xFF0B5E4E)
val BrandGreenLight = Color(0xFF14806A)

/**
 * Logo de Vitrina POS dibujado (la "v" con la etiqueta de precio, igual que el ícono de la app): nítido en cualquier tamaño.
 * [tile]: con su cuadro verde de fondo.
 */
@Composable
fun VitrinaLogo(size: Dp, modifier: Modifier = Modifier, tile: Boolean = true) {
    androidx.compose.foundation.Canvas(modifier.size(size).then(if (tile) Modifier.clip(RoundedCornerShape(size * 0.27f)).background(BrandGreen) else Modifier)) {
        val k = this.size.minDimension / 120f
        // La "v": puntos del ícono (caja de 120), x' = 32.44 + 0.104·x, y' = 94 − 0.104·y.
        val pts = listOf(162f to 0f, 3f to 528f, 175f to 528f, 266f to 134f, 270f to 134f, 365f to 528f, 527f to 528f, 368f to 0f)
        val v = androidx.compose.ui.graphics.Path().apply {
            pts.forEachIndexed { i, (x, y) ->
                val px = (32.44f + 0.104f * x) * k; val py = (94f - 0.104f * y) * k
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        drawPath(v, Color(0xFFFBFAF6))
        // La etiqueta: un cuadro girado 45° con su hueco.
        val tag = androidx.compose.ui.graphics.Path().apply {
            fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
            addRect(androidx.compose.ui.geometry.Rect(82f * k, 18f * k, 102f * k, 38f * k))
            addOval(androidx.compose.ui.geometry.Rect(84.4f * k, 20.4f * k, 89.6f * k, 25.6f * k))
        }
        rotate(45f, androidx.compose.ui.geometry.Offset(92f * k, 28f * k)) { drawPath(tag, Color(0xFFE4572E)) }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, message: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(72.dp).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp)) }
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = AppTheme.extra.muted, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(4.dp)); action() }
    }
}

@Composable
fun SearchBox(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, onSubmit: (() -> Unit)? = null, scanField: Boolean = false,
    trailingExtra: (@Composable () -> Unit)? = null,
    visual: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        visualTransformation = visual,
        // El buscador de Vender también recibe lo que escribe el lector (no cuenta como "otro campo").
        modifier = if (scanField) modifier else modifier.then(Modifier.typingField()),
        singleLine = true,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = if (value.isNotEmpty() || trailingExtra != null) ({
            Row(verticalAlignment = Alignment.CenterVertically) {
                trailingExtra?.invoke()
                if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(Icons.Rounded.Close, "Borrar") }
            }
        }) else null,
        shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSubmit?.invoke() }, onDone = { onSubmit?.invoke() }),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedBorderColor = AppTheme.extra.line,
        ),
    )
}

// ---------- Campos de formulario ----------

/**
 * Dentro de una ficha larga (la del producto): los campos blancos con un borde que se ve bien sobre el fondo gris y el
 * "*" de lo obligatorio en naranja. Fuera de ahí los campos quedan como siempre.
 */
val LocalFormFields = androidx.compose.runtime.staticCompositionLocalOf { false }

/** La raya de los campos y las tarjetas: más marcada dentro de [LocalFormFields]. */
@Composable
fun formLine(): Color = if (!LocalFormFields.current) AppTheme.extra.line
    else if (AppTheme.extra.isDark) Color(0xFF4A524F) else Color(0xFFC3CDC9)

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
    focusedContainerColor = MaterialTheme.colorScheme.surface,
    unfocusedBorderColor = formLine(),
)

/** El título de un campo; dentro de [LocalFormFields], el " *" del final sale en naranja. */
@Composable
fun FieldLabel(label: String) {
    if (LocalFormFields.current && label.endsWith(" *")) {
        val star = AppTheme.extra.cta
        Text(androidx.compose.ui.text.buildAnnotatedString {
            append(label.dropLast(1))
            pushStyle(androidx.compose.ui.text.SpanStyle(color = star, fontWeight = FontWeight.Bold)); append("*"); pop()
        })
    } else Text(label)
}

/**
 * Un encendido/apagado que no se pasa por alto ("Controlar existencias", "Con IMEI o número de serie"…): la fila entera
 * con su título, la explicación, "Apagado"/"Encendido" y el interruptor. Apagado va en naranja suave (con el interruptor
 * blanco de borde oscuro, que se ve) y encendido en verde suave. Se cambia tocando cualquier parte de la fila.
 */
@Composable
fun ToggleRow(
    title: String, subtitle: String?, on: Boolean, onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier, tag: String? = null,
) {
    val ex = AppTheme.extra
    val cs = MaterialTheme.colorScheme
    val dark = ex.isDark
    val shape = RoundedCornerShape(14.dp)
    // En el celular (fila angosta) "Apagado"/"Encendido" va debajo del texto, para que el título no se parta.
    var narrow by remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val offInk = if (dark) ex.cta else Color(0xFFB94A17)
    val bg = if (on) (if (dark) Color(0xFF1A2A25) else Color(0xFFEEF7F4)) else (if (dark) Color(0xFF2C211B) else Color(0xFFFFF6F1))
    val line = if (on) cs.primary.copy(alpha = if (dark) 0.45f else 0.35f) else ex.cta.copy(alpha = if (dark) 0.5f else 0.45f)
    Row(
        modifier.fillMaxWidth().onSizeChanged { narrow = with(density) { it.width.toDp() } < 420.dp }
            .clip(shape).background(bg).border(1.5.dp, line, shape)
            .toggleable(value = on, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .padding(start = 14.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pill: @Composable () -> Unit = {
            Text(
                if (on) "Encendido" else "Apagado", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                color = if (on) ex.ok else offInk,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) cs.primary.copy(alpha = 0.14f) else ex.cta.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, fontSize = 12.5.sp, lineHeight = 16.sp, color = ex.muted)
            if (narrow) { Spacer(Modifier.height(5.dp)); pill() }
        }
        Spacer(Modifier.width(if (narrow) 10.dp else 8.dp))
        if (!narrow) { pill(); Spacer(Modifier.width(10.dp)) }
        val knob = if (dark) Color(0xFFB4BDBA) else Color(0xFF4F5B57)
        androidx.compose.material3.Switch(
            checked = on, onCheckedChange = null,
            colors = androidx.compose.material3.SwitchDefaults.colors(
                uncheckedTrackColor = cs.surface, uncheckedBorderColor = knob, uncheckedThumbColor = knob,
            ),
        )
    }
}

@Composable
fun TextInput(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboard: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    minLines: Int = 1,
    error: String? = null,
    prefix: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    placeholder: String? = null,
    visual: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    /** Aviso debajo del campo cuando no hay [error] (en verde o amarillo con [hintColor]). */
    hint: String? = null,
    hintColor: Color = Color.Unspecified,
    /** Color del borde y del título (por ejemplo amarillo si hay que revisarlo). */
    accent: Color? = null,
    capitalization: androidx.compose.ui.text.input.KeyboardCapitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
) {
    val base = fieldColors()
    val dialogKeys = LocalDialogKeys.current
    val colors = if (accent == null) base else OutlinedTextFieldDefaults.colors(
        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
        focusedContainerColor = MaterialTheme.colorScheme.surface,
        unfocusedBorderColor = accent, focusedBorderColor = accent,
        unfocusedLabelColor = accent, focusedLabelColor = accent,
    )
    val support: (@Composable () -> Unit)? = error?.let { { Text(it) } } ?: hint?.let { { Text(it, color = hintColor) } }
    if (!singleLine) {
        // Nota de varias líneas: Shift+Enter baja de línea (en una ventana, Enter solo guarda: ver DialogKeys).
        var tfv by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(value, androidx.compose.ui.text.TextRange(value.length))) }
        val shown = if (tfv.text == value) tfv else androidx.compose.ui.text.input.TextFieldValue(value, androidx.compose.ui.text.TextRange(
            tfv.selection.start.coerceAtMost(value.length), tfv.selection.end.coerceAtMost(value.length)))
        OutlinedTextField(
            value = shown,
            onValueChange = { tfv = it; if (it.text != value) onChange(it.text) },
            visualTransformation = visual,
            label = { FieldLabel(label) },
            modifier = modifier.then(Modifier.typingField()).onPreviewKeyEvent { e ->
                val shiftEnter = (e.key == Key.Enter || e.key == Key.NumPadEnter) && e.isShiftPressed
                if (shiftEnter && e.type == KeyEventType.KeyDown) {
                    val sel = shown.selection
                    val t = shown.text.replaceRange(sel.min, sel.max, "\n")
                    tfv = androidx.compose.ui.text.input.TextFieldValue(t, androidx.compose.ui.text.TextRange(sel.min + 1))
                    onChange(t)
                }
                shiftEnter
            },
            singleLine = false,
            minLines = minLines,
            isError = error != null,
            supportingText = support,
            prefix = prefix?.let { { Text(it) } },
            trailingIcon = trailing,
            placeholder = placeholder?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitalization),
            shape = RoundedCornerShape(14.dp),
            colors = colors,
        )
        return
    }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        visualTransformation = visual,
        label = { FieldLabel(label) },
        modifier = modifier.then(Modifier.typingField()),
        singleLine = true,
        minLines = minLines,
        isError = error != null,
        supportingText = support,
        prefix = prefix?.let { { Text(it) } },
        trailingIcon = trailing,
        placeholder = placeholder?.let { { Text(it) } },
        // En una ventana, la tecla "Listo" del teclado de la pantalla hace lo del botón principal (como Enter).
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitalization,
            imeAction = if (dialogKeys != null) androidx.compose.ui.text.input.ImeAction.Done else androidx.compose.ui.text.input.ImeAction.Default),
        keyboardActions = if (dialogKeys != null) androidx.compose.foundation.text.KeyboardActions(onDone = {
            if (!dialogKeys.enter()) defaultKeyboardAction(androidx.compose.ui.text.input.ImeAction.Done)
        }) else androidx.compose.foundation.text.KeyboardActions.Default,
        shape = RoundedCornerShape(14.dp),
        colors = colors,
    )
}

/** Campo de dinero: guarda el texto mientras se escribe y entrega centavos. */
@Composable
fun MoneyInput(
    cents: Long?,
    onChange: (Long?) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    error: String? = null,
    hint: String? = null,
    hintColor: Color = Color.Unspecified,
    accent: Color? = null,
) {
    val app = LocalAppState.current
    var text by remember { mutableStateOf(cents?.let { Money.toInput(it) } ?: "") }
    LaunchedEffect(cents) {
        val parsed = Money.parse(text)
        if (parsed != cents) text = cents?.let { Money.toInput(it) } ?: ""
    }
    TextInput(
        value = text,
        onChange = { t ->
            val clean = t.filter { it.isDigit() || it == '.' || it == ',' }
            text = clean
            onChange(Money.parse(clean))
        },
        label = label,
        modifier = modifier,
        keyboard = KeyboardType.Decimal,
        error = error,
        prefix = app.settings.currencySymbol,
        hint = hint, hintColor = hintColor, accent = accent,
    )
}

@Composable
fun QtyInput(value: Double?, onChange: (Double?) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth()) {
    var text by remember { mutableStateOf(value?.fmtQty() ?: "") }
    LaunchedEffect(value) {
        if (parseQty(text) != value) text = value?.fmtQty() ?: ""
    }
    TextInput(
        value = text,
        onChange = { t ->
            val clean = t.filter { it.isDigit() || it == '.' || it == ',' }
            text = clean
            onChange(parseQty(clean))
        },
        label = label,
        modifier = modifier,
        keyboard = KeyboardType.Decimal,
    )
}

/** Selector desplegable con apariencia de campo de texto. */
@Composable
fun <T> DropdownField(
    label: String,
    selected: T?,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T?) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    noneLabel: String? = "Ninguno",
    footer: (@Composable (close: () -> Unit) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    val shown = selected?.let(optionLabel) ?: (noneLabel ?: "")
    Box(modifier) {
        // El campo no corta con "…" (se corre de lado): el texto se dibuja encima, en una línea y con "…" si no cabe.
        OutlinedTextField(
            value = shown,
            onValueChange = {},
            readOnly = true,
            label = { FieldLabel(label) },
            trailingIcon = { Icon(Icons.Rounded.ExpandMore, null) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors(),
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(color = Color.Transparent),
        )
        Box(Modifier.matchParentSize().padding(top = 8.dp, start = 16.dp, end = 48.dp), contentAlignment = Alignment.CenterStart) {
            Text(shown, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
        }
        Box(Modifier.matchParentSize().padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).clickable { open = true }.testTag("lista-$label"))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (noneLabel != null) DropdownMenuItem(text = { Text(noneLabel) }, onClick = { open = false; onSelect(null) })
            options.forEach { o -> DropdownMenuItem(text = { Text(optionLabel(o)) }, onClick = { open = false; onSelect(o) }) }
            footer?.invoke { open = false }
        }
    }
}

@Composable
fun QtyStepper(qty: Double, onChange: (Double) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { onChange(qty - 1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Remove, "Menos", Modifier.size(18.dp)) }
        Text(qty.fmtQty(), fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 26.dp), textAlign = TextAlign.Center)
        IconButton(onClick = { onChange(qty + 1) }, modifier = Modifier.size(36.dp)) { Icon(Icons.Rounded.Add, "Más", Modifier.size(18.dp)) }
    }
}

@Composable
fun KeyValue(label: String, value: String, modifier: Modifier = Modifier, strong: Boolean = false, valueColor: Color = Color.Unspecified) {
    Row(modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = if (strong) MaterialTheme.colorScheme.onSurface else AppTheme.extra.muted, modifier = Modifier.weight(1f),
            style = if (strong) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
        Text(value, style = if (strong) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold), color = valueColor)
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
    /**
     * Enter confirma. Por omisión no: es la pregunta de "¿seguro?" antes de borrar, anular o cambiar algo, y ahí hay que
     * tocar el botón (Esc sí cancela).
     */
    enter: Boolean = false,
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            val ok = { onDismiss(); onConfirm() }
            val label: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
                Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
            if (enter && !destructive) EnterTextButton(onClick = ok, content = label) else TextButton(onClick = ok, content = label)
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Hoja a pantalla completa con encabezado, para elegir cliente o producto. */
@Composable
fun PickerDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogKeysBox(onDismiss) {
        Surface(
            Modifier.fillMaxWidth(0.94f).widthIn(max = 560.dp).fillMaxHeight(0.88f),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Cerrar") }
                }
                content()
            }
        }
        }
    }
}

@Composable
fun ClientPickerDialog(clients: List<Client>, onPick: (Client?) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    PickerDialog("Elegir cliente", onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SearchBox(q, { q = it }, "Buscar por nombre, teléfono o documento", Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppCard(Modifier.weight(1f), onClick = { onPick(null) }, padding = PaddingValues(12.dp)) {
                    Text("Consumidor final", fontWeight = FontWeight.SemiBold)
                }
                AppCard(Modifier.weight(1f), onClick = onNew, padding = PaddingValues(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("+ Nuevo cliente", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        // Los archivados (67) no salen al elegir cliente.
        val list = clients.filter { c ->
            c.archived == 0L && (q.isBlank() || listOf(c.name, c.phone, c.docId).any { it.contains(q.trim(), ignoreCase = true) })
        }
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(list, key = { it.id }) { c ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(c) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(c.name)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        // Venta al por mayor (85): el cliente por mayor lleva su letrero.
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                            if (c.wholesale == 1L && com.vitrinapos.LocalAppState.current.settings.wholesaleOn) { Spacer(Modifier.width(6.dp)); com.vitrinapos.ui.screens.WholesaleBadge() }
                        }
                        val sub = listOf(c.phone, c.docId).filter { it.isNotBlank() }.joinToString(" · ")
                        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted)
                    }
                }
            }
        }
    }
}

@Composable
fun ProductPickerDialog(products: List<Product>, onPick: (Product) -> Unit, onDismiss: () -> Unit, title: String = "Agregar producto") {
    var q by remember { mutableStateOf("") }
    val app = LocalAppState.current
    PickerDialog(title, onDismiss) {
        SearchBox(q, { q = it }, "Buscar por nombre o código", Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        val list = products.filter { it.matches(q) }
        TouchLazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(list, key = { it.id }) { p ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(p) }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProductImage(p.imagePath, p.name, Modifier.size(52.dp), textSize = 15)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(p.code.ifBlank { "Sin código" }, style = MaterialTheme.typography.bodySmall, color = AppTheme.extra.muted)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Money.format(p.price, app.settings.currencySymbol), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
                        StockPill(p)
                    }
                }
            }
        }
    }
}

/** Texto sin acentos y en minúsculas, para buscar ("cafe" encuentra "Café"). */
fun String.plain(): String = java.text.Normalizer.normalize(this, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

/** Busca por nombre, variante, código (y códigos de productos unidos) o descripción; cada palabra debe aparecer. */
fun Product.matches(q: String): Boolean {
    val words = q.trim().plain().split(' ').filter { it.isNotBlank() }
    if (words.isEmpty()) return true
    val hay = "$name $variantName $code $altCodes $description $activeIngredient $lab".plain()
    // Un código leído con el lector en otro idioma de teclado ("'" en vez de "-") también lo encuentra.
    return words.all { w -> hay.contains(w) || com.vitrinapos.data.ScanCodes.layoutVariants(w).any { hay.contains(it) } }
}

@Composable
fun Divider() = HorizontalDivider(color = AppTheme.extra.line)

@Composable
fun BoxScope.CountBadge(count: String, modifier: Modifier = Modifier) {
    Box(
        // Con decimales (libras de la báscula) se estira en vez de apretar el número.
        modifier.align(Alignment.TopEnd).padding(6.dp).height(24.dp).widthIn(min = 24.dp).clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.cta)
            .padding(horizontal = if (count.length > 2) 7.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) { Text(count, color = AppTheme.extra.onCta, style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold), maxLines = 1) }
}

@Composable
fun Modifier.outlined(shape: Shape = RoundedCornerShape(16.dp)) = this.border(1.dp, AppTheme.extra.line, shape)

/**
 * Corrutinas de pantalla: si una acción falla (por ejemplo, sin conexión con el equipo principal)
 * se muestra el motivo en vez de cerrar la app.
 */
@Composable
fun rememberSafeScope(): kotlinx.coroutines.CoroutineScope {
    val app = LocalAppState.current
    val handler = remember(app) {
        kotlinx.coroutines.CoroutineExceptionHandler { _, e -> app.toast(e.message ?: "Ocurrió un error") }
    }
    val base = androidx.compose.runtime.rememberCoroutineScope { handler }
    // Cada toque lleva su propia marca: así el núcleo reconoce un toque repetido del mismo botón y no lo repite.
    return remember(base) {
        object : kotlinx.coroutines.CoroutineScope {
            override val coroutineContext get() = base.coroutineContext + com.vitrinapos.data.UiTap()
        }
    }
}

/** Si se está guardando algo que pidió un toque (para que los botones de guardar lo muestren). */
@Composable
fun rememberSaving(): Boolean {
    val n by LocalAppState.current.repo.working.collectAsState()
    return n > 0
}

/** Texto de un botón de guardar: con una ruedita y "Guardando…" mientras trabaja, para que no se toque otra vez. */
@Composable
fun SavingLabel(text: String, saving: Boolean, color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified) {
    if (!saving) { Text(text, fontWeight = FontWeight.Bold, color = color); return }
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = androidx.compose.material3.LocalContentColor.current)
        Spacer(Modifier.width(10.dp))
        Text("Guardando…", fontWeight = FontWeight.Bold, color = color)
    }
}

/** Pide el PIN de un administrador para algo fuera de los límites del usuario. */
@Composable
fun AdminAuthDialog(title: String, message: String, onAuthorized: (String) -> Unit, onDismiss: () -> Unit) {
    val app = com.vitrinapos.LocalAppState.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (!app.needsAdminAuth) onAuthorized(app.repo.currentUser.value?.name ?: "") }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message)
                Text("Un administrador debe autorizarlo con su PIN. Queda anotado.", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextInput(pin, { pin = it.filter(Char::isDigit).take(8); error = null }, "PIN del administrador", keyboard = KeyboardType.NumberPassword,
                    visual = androidx.compose.ui.text.input.PasswordVisualTransformation(), error = error)
            }
        },
        confirmButton = {
            val authScope = androidx.compose.runtime.rememberCoroutineScope()
            EnterTextButton(enabled = pin.length >= 4, onClick = { authScope.launch {
                val (r, name) = app.repo.authorizeAdminAnywhere(pin)
                when (r) {
                    is com.vitrinapos.data.Repository.PinResult.Ok -> { app.toast("Autorizado por $name"); onAuthorized(name ?: "") }
                    is com.vitrinapos.data.Repository.PinResult.Locked -> { error = "Demasiados intentos. Espera unos minutos."; pin = "" }
                    is com.vitrinapos.data.Repository.PinResult.Wrong -> { error = "PIN incorrecto. Quedan ${r.attemptsLeft} intentos."; pin = "" }
                }
            } }) { Text("Autorizar") }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Marca la pantalla con cambios sin guardar: al volver atrás se pregunta antes de perderlos. */
@Composable
fun TrackUnsaved(dirty: Boolean) {
    val app = LocalAppState.current
    val screen = remember { app.current }
    androidx.compose.runtime.SideEffect { if (dirty) app.unsaved = screen else if (app.unsaved == screen) app.unsaved = null }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (app.unsaved == screen) app.unsaved = null } }
}

/**
 * FilterChip sin la sombra que el sistema le pone al pasar el mouse: como el fondo del chip es transparente,
 * la sombra se veía por dentro y el texto parecía sombreado (modo claro, Windows y Mac).
 */
@Composable
fun FlatFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    shape: Shape = androidx.compose.material3.FilterChipDefaults.shape,
    colors: androidx.compose.material3.SelectableChipColors = androidx.compose.material3.FilterChipDefaults.filterChipColors(),
    border: BorderStroke? = androidx.compose.material3.FilterChipDefaults.filterChipBorder(enabled, selected),
) = androidx.compose.material3.FilterChip(
    selected = selected, onClick = onClick, label = label, modifier = modifier, enabled = enabled, leadingIcon = leadingIcon,
    trailingIcon = trailingIcon, shape = shape, colors = colors, border = border,
    elevation = androidx.compose.material3.FilterChipDefaults.filterChipElevation(
        elevation = 0.dp, pressedElevation = 0.dp, focusedElevation = 0.dp, hoveredElevation = 0.dp, draggedElevation = 0.dp, disabledElevation = 0.dp,
    ),
)

/**
 * Un nombre de archivo que vale en Windows, Mac y Android: sin / \\ : * ? " < > | ni saltos de línea (un cliente
 * "Taller J/R" o "¿Ana?" hacía fallar el PDF), y no muy largo.
 */
fun safeFileName(name: String): String =
    name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().trimEnd('.').take(120).ifBlank { "documento" }
