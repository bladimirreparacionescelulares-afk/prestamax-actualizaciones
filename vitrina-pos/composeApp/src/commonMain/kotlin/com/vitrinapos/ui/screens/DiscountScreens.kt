package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.DiscountInfo
import com.vitrinapos.data.Offers
import com.vitrinapos.data.Time
import com.vitrinapos.data.fullName
import com.vitrinapos.db.Product
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.EnterButton
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/** La rebaja del precio en la ficha: ninguna, un precio de oferta (RD$) o un descuento (%). Uno u otro, nunca los dos. */
enum class PriceCut { NONE, OFFER, DISCOUNT }

/** Las tres opciones arriba de la rebaja: "Sin rebaja · Precio de oferta (RD$) · Descuento (%)". La elegida, en verde. */
@Composable
fun PriceCutChoice(mode: PriceCut, onChange: (PriceCut) -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, com.vitrinapos.ui.components.formLine()),
        modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) {
            listOf(Triple(PriceCut.NONE, "Sin rebaja", "rebaja-ninguna"), Triple(PriceCut.OFFER, "Precio de oferta (RD$)", "rebaja-oferta"),
                Triple(PriceCut.DISCOUNT, "Descuento (%)", "rebaja-descuento")).forEach { (m, label, tag) ->
                val on = m == mode
                Surface(onClick = { onChange(m) }, color = if (on) primary else Color.Transparent, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(tag)) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 6.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                        Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
                            color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

/** Chip de los atajos (5 %, 10 %…, fechas): el elegido con fondo verde claro y borde verde, como en las maquetas. */
@Composable
internal fun CutChip(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val primary = MaterialTheme.colorScheme.primary
    Surface(
        onClick = onClick, shape = RoundedCornerShape(10.dp), color = if (selected) primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) primary else com.vitrinapos.ui.components.formLine()),
        modifier = Modifier.heightIn(min = 40.dp).testTag(tag),
    ) {
        androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
            Text(label, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, maxLines = 1, color = if (selected) primary else MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Atajos para la fecha de una oferta o un descuento: sin fecha, una semana, quince días o hasta fin de mes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CutDateChips(until: String, onUntil: (String) -> Unit, tag: String) {
    val today = Time.local(Time.now()).date
    val endOfMonth = LocalDate(today.year, today.monthNumber, 1).plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Sin fecha" to null, "1 semana" to today.plus(6, DateTimeUnit.DAY), "15 días" to today.plus(14, DateTimeUnit.DAY), "Fin de mes" to endOfMonth)
            .forEachIndexed { i, (label, d) ->
                val text = d?.let { Offers.input(it) } ?: ""
                CutChip(label, until == text, "$tag-$i") { onUntil(text) }
            }
    }
}

/** El campo del por ciento (solo números, de 1 a 90) con el "%" al lado. */
@Composable
internal fun PctField(text: String, onText: (String) -> Unit, modifier: Modifier, tag: String, error: String? = null) {
    TextInput(text, { t -> onText(t.filter { it.isDigit() }.take(2)) }, "Descuento", modifier.testTag(tag), keyboard = KeyboardType.Number,
        error = error, accent = if (text.isNotEmpty() && error == null) MaterialTheme.colorScheme.primary else null,
        trailing = { Text("%", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp) })
}

/**
 * El campo "Hasta (opcional)" de un descuento: vacío = sin fecha, se queda hasta que lo quites. Vacío dice en gris
 * "Sin fecha · siempre" con el título arriba (como en la maqueta), aunque no esté tocado.
 */
@Composable
internal fun UntilField(until: String, onUntil: (String) -> Unit, modifier: Modifier, tag: String, error: String? = null) {
    val muted = AppTheme.extra.muted
    val empty = remember(muted) { NoDateText(muted) }
    com.vitrinapos.ui.components.DatePickerField(until, onUntil, "Hasta (opcional)", modifier, future = true, error = error, tag = tag, visual = empty,
        min = com.vitrinapos.data.Time.local(com.vitrinapos.data.Time.now()).date, title = "¿Hasta cuándo?", noneLabel = "Sin fecha")
}

/** Muestra "Sin fecha · siempre" en gris mientras el campo está vacío (lo escrito se ve tal cual). */
private class NoDateText(private val color: Color) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText =
        if (text.isNotEmpty()) TransformedText(text, OffsetMapping.Identity)
        else TransformedText(AnnotatedString("Sin fecha · siempre", SpanStyle(color = color, fontSize = 13.sp)), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = 0
            override fun transformedToOriginal(offset: Int) = 0
        })
}

/** El aviso amarillo de "debajo del costo" (no impide guardar: se pregunta antes). */
@Composable
internal fun BelowCostNote(text: String, tag: String = "rebaja-costo") {
    Text(text, color = AppTheme.extra.warn, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag(tag))
}

/**
 * "Descuento (%)" en la ficha: el por ciento con sus atajos (5 a 25 %), hasta cuándo (vacío = siempre) y, en verde, a
 * cuánto se vende y la ganancia. El descuento se calcula solo si cambia el precio.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.DiscountFields(
    price: Long?, cost: Long?, pctText: String, onPct: (String) -> Unit, until: String, onUntil: (String) -> Unit, error: String?, dateError: String?,
) {
    val sym = LocalAppState.current.settings.currencySymbol
    BoxWithConstraints {
        val narrow = maxWidth < 300.dp
        if (narrow) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PctField(pctText, onPct, Modifier.fillMaxWidth(), "descuento-pct", error)
            UntilField(until, onUntil, Modifier.fillMaxWidth(), "descuento-hasta", dateError)
        } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PctField(pctText, onPct, Modifier.weight(1f), "descuento-pct", error)
            UntilField(until, onUntil, Modifier.weight(1f), "descuento-hasta", dateError)
        }
    }
    val pct = pctText.toIntOrNull() ?: 0
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Offers.QUICK_PCTS.forEach { q -> CutChip("$q %", pct == q, "descuento-$q") { onPct(q.toString()) } }
    }
    if (pct > 0) CutDateChips(until, onUntil, "descuento-fecha")
    val summary = price?.let { p -> Offers.discountSummary(p, DiscountInfo(pct, Offers.parseInput(until)?.toString() ?: ""), cost, sym) }
    if (summary != null && error == null && dateError == null) {
        Text(summary, color = AppTheme.extra.ok, fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 17.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.okSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag("descuento-resumen"))
    }
}

/** La explicación de abajo: "Oferta: un precio fijo… Descuento: un % que se queda… Uno u otro, nunca los dos juntos." */
@Composable
fun PriceCutExplainer() {
    val ex = AppTheme.extra
    Text(buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("Oferta") }
        append(": un precio fijo, casi siempre por unos días. ")
        withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("Descuento") }
        append(": un % que se queda hasta que lo quites. Uno u otro, nunca los dos juntos.")
    }, fontSize = 12.5.sp, lineHeight = 17.sp, color = ex.muted)
}

/** El letrero chico de las listas del catálogo: rojo "−10 %" con descuento, naranja "Oferta" con oferta. Nada sin rebaja. */
@Composable
fun PriceCutPill(p: Product, modifier: Modifier = Modifier) {
    val ex = AppTheme.extra
    when {
        Offers.discountActive(p) -> Pill("−${p.discountPct} %", ex.danger, ex.dangerSoft, modifier.testTag("pildora-descuento"))
        Offers.offerActive(p) -> Pill("Oferta", ex.cta, ex.cta.copy(alpha = 0.14f), modifier.testTag("pildora-oferta"))
    }
}

/**
 * "Poner descuento a 12 productos" (Catálogo, al elegir varios): el por ciento con atajos (o "Quitar descuento"), hasta
 * cuándo y, en amarillo, a cuántos se les quita la oferta y cuáles quedarían debajo del costo (a esos no se les pone).
 * [onConfirm] recibe el por ciento (0 = quitar) y el último día ("2026-12-31"; vacío = sin fecha).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BulkDiscountDialog(products: List<Product>, categoryName: String?, onDismiss: () -> Unit, subtitle: String = "seleccionados en el catálogo", onConfirm: (Int, String) -> Unit) {
    var pctText by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf(false) }
    var until by remember { mutableStateOf("") }
    val n = products.size
    val pct = if (remove) 0 else pctText.toIntOrNull() ?: 0
    val day = Offers.parseInput(until)
    val dateError = if (until.isNotBlank() && day == null) "Usa día/mes/año" else if (day != null && day < Time.local(Time.now()).date) "Esa fecha ya pasó" else null
    val pctError = if (!remove && pctText.isNotEmpty() && pct !in 1..Offers.MAX_PCT) "Del 1 al ${Offers.MAX_PCT} %" else null
    val plan = remember(products, pct) { Offers.plan(products, pct) }
    fun prods(k: Int) = "$k ${if (k == 1) "producto" else "productos"}"
    val ready = dateError == null && pctError == null && (remove || pct in 1..Offers.MAX_PCT) && plan.apply.isNotEmpty()
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(if (n == 1) "Poner descuento a 1 producto" else "Poner descuento a $n productos", fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, lineHeight = 26.sp)
                Text((if (categoryName != null) "Categoría $categoryName · " else "") + subtitle, fontSize = 14.sp, lineHeight = 19.sp,
                    color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
            }
        },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!remove) PctField(pctText, { pctText = it }, Modifier.fillMaxWidth(), "lote-pct", pctError)
                else Text("Se les quita el descuento y vuelven a su precio normal (las ofertas no se tocan).", fontSize = 14.sp, lineHeight = 19.sp,
                    modifier = Modifier.testTag("lote-quitar-texto"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 10, 15, 20).forEach { q -> CutChip("$q %", !remove && pct == q, "lote-$q") { remove = false; pctText = q.toString() } }
                    CutChip("Quitar descuento", remove, "lote-quitar") { remove = !remove }
                }
                if (!remove) UntilField(until, { until = it }, Modifier.fillMaxWidth(), "lote-hasta", dateError)
                if (!remove && pct in 1..Offers.MAX_PCT) {
                    val offers = plan.withOffer.size
                    val below = plan.belowCost
                    val parts = listOfNotNull(
                        offers.takeIf { it > 0 }?.let { k -> buildAnnotatedString {
                            append("$k de los $n ${if (k == 1) "tiene" else "tienen"} "); withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append("oferta") }
                            append(" ahora: se les quita la oferta y queda el descuento.")
                        } },
                        below.takeIf { it.isNotEmpty() }?.let { b -> buildAnnotatedString {
                            append("${b.size} ${if (b.size == 1) "quedaría" else "quedarían"} debajo del costo y "); withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(if (b.size == 1) "no se le pone" else "no se les pone") }
                            append(": " + b.joinToString(", ") { it.fullName } + ".")
                        } },
                    )
                    if (parts.isNotEmpty()) Text(buildAnnotatedString { parts.forEachIndexed { i, p -> if (i > 0) append(" "); append(p) } },
                        color = AppTheme.extra.warn, fontSize = 13.sp, lineHeight = 18.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(horizontal = 12.dp, vertical = 9.dp).testTag("lote-aviso"))
                }
                if (remove && plan.apply.isEmpty()) Text("Ninguno de los elegidos tiene descuento.", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
        },
        confirmButton = {
            EnterButton(onClick = { if (ready) onConfirm(pct, day?.toString() ?: "") }, enabled = ready, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("lote-poner")) {
                Text(when {
                    remove -> "Quitar descuento a ${prods(plan.apply.size)}"
                    pct in 1..Offers.MAX_PCT -> "Poner $pct % a ${prods(plan.apply.size)}"
                    else -> "Escribe el descuento"
                }, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar", fontWeight = FontWeight.Bold) } },
    )
}
