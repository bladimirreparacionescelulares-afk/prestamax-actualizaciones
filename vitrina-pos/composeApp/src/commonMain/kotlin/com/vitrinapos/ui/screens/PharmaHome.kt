package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.Lots
import com.vitrinapos.data.Money
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.components.touchVerticalScroll

/** Azul de lo que paga el seguro (igual en claro y oscuro, más suave en oscuro). */
private val InsBlue = Color(0xFF1E63C6)
private val InsBlueDark = Color(0xFF7FB0F5)

/**
 * Inicio de la farmacia: lo del día (vendido, con seguro), lo que vence, lo que hay que pedir,
 * lo que deben las ARS y los controlados vendidos hoy. En la computadora va en dos columnas.
 */
@Composable
fun PharmaHomeScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val sym = s.currencySymbol
    val now = rememberNow()
    val dayStart = Time.startOfDay(now)
    val insuranceOn = app.insuranceOn(s)
    val recent by app.repo.recentSales.collectAsState()
    var sold by remember { mutableStateOf(0L to 0L) }
    var reorder by remember { mutableStateOf<List<Repository.Reorder>>(emptyList()) }
    var book by remember { mutableStateOf<List<Repository.BookRow>>(emptyList()) }
    LaunchedEffect(dayStart, recent) {
        sold = runCatching { app.repo.salesSummary(dayStart) }.getOrDefault(0L to 0L)
        book = runCatching { app.repo.controlledBook(dayStart, Time.addDays(dayStart, 1)) }.getOrDefault(emptyList()).filter { it.move.qty < 0 }
    }
    LaunchedEffect(dayStart) { reorder = runCatching { app.repo.reorderSuggestions(30) }.getOrDefault(emptyList()).filter { it.suggested > 0 } }
    val lots by remember { app.repo.lotsFlow() }.collectAsState(emptyList())
    val products by app.repo.products.collectAsState()
    val byId = products.associateBy { it.id }
    val rows = lots.filter { it.branchId == app.repo.branchId && it.qty > 0 }.map { ExpiryRow(it, byId[it.productId]) }.sortedBy { it.lot.expiresAt }
    val expired = rows.filter { it.days < 0 }
    val soon = rows.filter { it.days in 0..60 }
    val insurers by app.repo.insurers.collectAsState()
    val auths by remember { app.repo.insuranceAuthsFlow() }.collectAsState(emptyList())
    val claims by remember { app.repo.insuranceClaimsFlow() }.collectAsState(emptyList())
    val owed = if (insuranceOn) insuranceSummaries(insurers, auths, claims).filter { it.owed > 0 } else emptyList()
    val insuredToday = auths.filter { it.createdAt >= dayStart && it.status != com.vitrinapos.data.InsuranceStatus.VOID }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(if (wide) 24.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (wide) {
                        Text("${Time.greeting()}, ${app.user?.name?.substringBefore(' ') ?: ""}".trimEnd(',', ' '), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text("${Time.weekday(now)} ${Time.longDate(now)} · ${Time.time(now)}", color = ex.muted, fontSize = 13.sp, maxLines = 1)
                    } else {
                        Text("${Time.greeting()}, ${app.user?.name?.substringBefore(' ') ?: ""}".trimEnd(',', ' '), color = ex.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(s.businessName, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (wide) {
                    OutlinedButton(onClick = { app.selectTab(Screen.Catalog) }, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Buscar medicamento")
                    }
                    Spacer(Modifier.width(10.dp))
                }
                if (app.allows(Screen.Pos)) Button(onClick = { app.selectTab(Screen.Pos) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.ShoppingCart, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Vender")
                }
            }
            SuspendedHomeCard()
            OfflineBanner()
            OfflineNoticesCard()
            PlanBanner()
            // Lo vencido que sigue en el estante va primero, en rojo.
            val canExpiry = app.allows(Screen.Expiry)
            if (expired.isNotEmpty() && !wide && canExpiry) ExpiredAlert(expired) { app.open(Screen.Expiry) }

            val canMoney = app.can(com.vitrinapos.data.Permission.SALES_HISTORY) || app.can(com.vitrinapos.data.Permission.REPORTS)
            val tiles = buildList {
                if (canMoney) add(Tile("Vendido hoy", Money.format(sold.second, sym).substringBefore('.'), "${sold.first} ${if (sold.first == 1L) "venta" else "ventas"}", null) { app.open(Screen.SalesHistory) })
                if (insuranceOn && canMoney && app.allows(Screen.Insurance)) add(Tile("Con seguro hoy", Money.format(insuredToday.sumOf { it.covered }, sym).substringBefore('.'),
                    "${insuredToday.size} ${if (insuredToday.size == 1) "venta" else "ventas"}" + if (wide) " · lo paga la ARS" else "", TileTone.BLUE) { app.open(Screen.Insurance) })
                if (canExpiry) add(Tile("Vencen en 60 días", "${soon.size} ${if (soon.size == 1) "lote" else "lotes"}",
                    // En el celular lo vencido ya sale en el aviso rojo de arriba: aquí, lo que vale al costo.
                    if (!wide) Money.format(soon.sumOf { it.value }, sym).substringBefore('.') + " al costo"
                    else (if (expired.isNotEmpty()) "${expired.size} ya ${if (expired.size == 1) "vencido" else "vencidos"} · " else "") + Money.format(soon.sumOf { it.value }, sym).substringBefore('.') + " al costo",
                    if (soon.isNotEmpty() || expired.isNotEmpty()) TileTone.WARN else null) { app.open(Screen.Expiry) })
                if (app.allows(Screen.Reorder)) add(Tile("Para pedir", "${reorder.size} ${if (reorder.size == 1) "producto" else "productos"}",
                    reorder.count { it.stock <= 0 }.takeIf { it > 0 }?.let { "$it ${if (it == 1) "agotado" else "agotados"}" } ?: "Pedido sugerido", null) { app.open(Screen.Reorder) })
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { tiles.forEach { PharmaTile(it, Modifier.weight(1f), big = true) } }
            else tiles.chunked(2).forEach { row -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { PharmaTile(it, Modifier.weight(1f)) }; if (row.size == 1) Spacer(Modifier.weight(1f)) } }

            val insuranceCard: @Composable () -> Unit = {
                if (insuranceOn && canMoney && app.allows(Screen.Insurance)) HomeListCard("Seguros por cobrar", if (wide) "Abrir seguros ›" else "Ver todo ›", { app.open(Screen.Insurance) }) {
                    if (owed.isEmpty()) Text("Las ARS no te deben nada por ahora.", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                    owed.take(4).forEachIndexed { i, r ->
                        HomeRow(i > 0, { app.open(Screen.InsurerClaims(r.insurer.id)) }, { InsurerAvatar(r.insurer.name, r.insurer.id, 38) }, r.insurer.name, shortState(r)) {
                            Text(Money.format(r.owed, sym).substringBefore('.'), fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                        }
                    }
                }
            }
            val controlledCard: @Composable () -> Unit = {
                if (book.isNotEmpty() && app.allows(Screen.ControlledBook)) HomeListCard("Controlados vendidos hoy", "Libro ›", { app.open(Screen.ControlledBook) }) {
                    book.take(5).forEachIndexed { i, b ->
                        val p = b.product
                        HomeRow(i > 0, { app.open(Screen.ControlledBook) }, { Initials(p?.name ?: "?", Color(0xFF7B1FA2)) },
                            "${p?.name ?: "Producto"} · ${fmtQty(-b.move.qty)} und",
                            listOfNotNull(b.rx?.doctor?.takeIf { it.isNotBlank() }, b.rx?.exequatur?.takeIf { it.isNotBlank() }?.let { "exequátur $it" }, b.saleNumber?.let { "Venta #$it" }).joinToString(" · ")) {
                            p?.controlled?.takeIf { it.isNotBlank() }?.let { Pill(it, ex.muted, MaterialTheme.colorScheme.surfaceContainerHigh) }
                        }
                    }
                }
            }
            val expiryCard: @Composable () -> Unit = {
                if (canExpiry) HomeListCard("Vence pronto", "Vencimientos ›", { app.open(Screen.Expiry) }) {
                    val list = (expired + soon).take(if (wide) 4 else 3)
                    if (list.isEmpty()) Text("Nada vence en los próximos 60 días.", color = ex.muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                    list.forEachIndexed { i, r ->
                        val gone = r.days < 0
                        HomeRow(i > 0, { app.open(Screen.Expiry) }, { Initials(r.product?.name ?: "?", if (gone) ex.danger else ex.warn) },
                            r.product?.name ?: "Producto", "Lote ${r.lot.lot} · ${fmtQty(r.lot.qty)} und" + if (gone) " · sácalo del estante" else "") {
                            if (gone) Pill("Vencido", ex.danger, ex.dangerSoft) else Pill(Lots.monthText(r.lot.expiresAt), ex.warn, ex.warnSoft)
                        }
                    }
                }
            }
            val reorderCard: @Composable () -> Unit = {
                if (reorder.isNotEmpty() && app.allows(Screen.Reorder)) HomeListCard("Pedido sugerido", "Hacer el pedido ›", { app.open(Screen.Reorder) }) {
                    reorder.sortedBy { it.stock }.take(3).forEachIndexed { i, r ->
                        HomeRow(i > 0, { app.open(Screen.Reorder) }, { Initials(r.product.name, MaterialTheme.colorScheme.primary) }, r.product.name,
                            (if (r.stock <= 0) "Agotado" else "Quedan ${fmtQty(r.stock)}") + Math.round(r.perDay * 30).let { m -> if (m > 0) " · se venden $m al mes" else " · bajo el mínimo" }) {
                            Text("pedir ${fmtQty(r.suggested)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
            }
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(12.dp)) { insuranceCard(); controlledCard() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { expiryCard(); reorderCard() }
            } else { insuranceCard(); expiryCard(); reorderCard(); controlledCard() }
            Spacer(Modifier.height(8.dp))
        }
    }
}

private enum class TileTone { BLUE, WARN }

private class Tile(val label: String, val value: String, val note: String, val tone: TileTone?, val onClick: () -> Unit)

@Composable
private fun PharmaTile(t: Tile, modifier: Modifier, big: Boolean = false) {
    val ex = AppTheme.extra
    val blue = if (ex.isDark) InsBlueDark else InsBlue
    val (bg, fg) = when (t.tone) {
        TileTone.BLUE -> blue.copy(alpha = if (ex.isDark) 0.16f else 0.09f) to blue
        TileTone.WARN -> ex.warnSoft to ex.warn
        null -> MaterialTheme.colorScheme.surface to MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(bg).border(1.dp, if (t.tone == null) ex.line else fg.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
            .clickable(onClick = t.onClick).padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Text(t.label, fontSize = 12.5.sp, color = ex.muted, maxLines = 1)
        Text(t.value, fontSize = if (big) 24.sp else 20.sp, fontWeight = FontWeight.Black, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t.note, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ExpiredAlert(expired: List<ExpiryRow>, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val first = expired.first()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ex.dangerSoft).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(Icons.Rounded.Warning, null, tint = ex.danger, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(if (expired.size == 1) "1 lote vencido en el estante" else "${expired.size} lotes vencidos en el estante", fontWeight = FontWeight.Bold, color = ex.danger)
            Text("${first.product?.name ?: "Producto"} · lote ${first.lot.lot} · venció ${Lots.monthText(first.lot.expiresAt)}" + if (expired.size > 1) " y otros" else "",
                fontSize = 12.5.sp, color = ex.danger.copy(alpha = 0.85f))
        }
        Text("Ver ›", fontWeight = FontWeight.Bold, color = ex.danger, fontSize = 13.5.sp)
    }
}

@Composable
private fun HomeListCard(title: String, link: String, onLink: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, modifier = Modifier.weight(1f))
            Text(link, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onLink).padding(4.dp))
        }
        content()
    }
}

@Composable
private fun HomeRow(divider: Boolean, onClick: () -> Unit, lead: @Composable () -> Unit, title: String, sub: String, trail: @Composable () -> Unit) {
    if (divider) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        lead()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        trail()
    }
}

@Composable
private fun Initials(name: String, color: Color) {
    val letters = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1) }.uppercase().ifBlank { "?" }
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(color.copy(alpha = if (AppTheme.extra.isDark) 0.22f else 0.12f)), contentAlignment = Alignment.Center) {
        Text(letters, color = color, fontWeight = FontWeight.Black, fontSize = 12.5.sp)
    }
}

private fun fmtQty(q: Double): String = if (q == Math.floor(q)) q.toLong().toString() else ((Math.round(q * 10) / 10.0)).toString()
