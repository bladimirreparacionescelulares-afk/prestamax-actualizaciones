@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashMembers
import com.vitrinapos.data.WashMembersReport
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.Product
import com.vitrinapos.db.WashMember
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.FlatFilterChip
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.QrCodeImage
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.initials
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

/** Enlace público del carnet del socio (con su clave y el enlace de la página del lavadero); null sin nube o sin enlace de reservas. */
fun AppState.washCardLink(code: String, secret: String): String? {
    val slug = com.vitrinapos.data.Bookings.washSlug(settingsNow)
    return if (bookingBaseUrl.isBlank() || slug.isBlank() || code.isBlank()) null else "$bookingBaseUrl/$slug/s/$code?k=$secret"
}

/** Mensaje de renovación de un socio, con el enlace a su carnet si lo hay. */
fun AppState.renewText(m: WashMember, products: List<Product>, link: String?): String {
    val s = settingsNow
    val price = products.firstOrNull { it.id == m.productId }?.let { Money.format(it.price, s.currencySymbol) } ?: ""
    val date = Time.date(m.paidUntil)
    return WashMembers.renewMessage(
        s.washRenewMsg, m.clientName.substringBefore(' '), m.planName, s.businessName, WashMembers.platesOf(m).joinToString(", "),
        date, price, link?.let { "Tu carnet: ${it.removePrefix("https://")}" } ?: "",
    )
}

/** Abre WhatsApp con el aviso de renovación y lo anota (para no repetirlo hoy). */
suspend fun AppState.remindMember(m: WashMember, products: List<Product>): Boolean {
    val number = whatsappNumber(m.phone, settingsNow.whatsappCountry) ?: run { toast("${m.clientName} no tiene un teléfono válido"); return false }
    if (bookingBaseUrl.isBlank()) loadBookingBase()
    val card = runCatching { repo.washMemberCard(m.id) }.getOrNull()
    // Si su cobro automático falló, el aviso lleva un enlace para pagar (o cambiar la tarjeta).
    val text = renewText(m, products, card?.let { washCardLink(it.first, it.second) }) + autoPayRetryLine(com.vitrinapos.data.Payments.AUTO_WASH, m.id)
    val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
    if (!platform.openUrl(url)) { platform.shareText(text, "Membresía"); toast("No se pudo abrir WhatsApp: el mensaje se copió") }
    runCatching { repo.markWashReminded(m.id) }
    return true
}

/** ¿Se le avisó hoy? */
fun WashMember.remindedToday(now: Long = Time.now()) = (remindedAt ?: 0L) >= Time.startOfDay(now)

// ---------------- Carnet ----------------

private val cardGreen = Color(0xFF0E7C66)
private val cardGreenDark = Color(0xFF0A5E4E)

/** El carnet como se ve (y como sale en el PDF). */
@Composable
fun MemberCardView(app: AppState, m: WashMember, code: String, qr: String, modifier: Modifier = Modifier) {
    val s = app.settings
    Box(modifier.widthIn(max = 380.dp).aspectRatio(1.586f).clip(RoundedCornerShape(18.dp))
        .background(Brush.linearGradient(listOf(cardGreen, cardGreenDark))).padding(16.dp)) {
        Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                    Text(initials(s.businessName), color = cardGreen, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(s.businessName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Carnet de socio", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text(m.planName.uppercase() + if (m.washes > 0) " · ${m.washes} lavados" else " · ilimitado", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp, maxLines = 1)
                    Text(m.clientName, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { WashMembers.platesOf(m).take(2).forEach { PlateTag(it) } }
                    Spacer(Modifier.height(8.dp))
                    Text("$code · ${if (m.monthly == 1L) "renueva" else "vence"} ${Time.date(m.paidUntil)}", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                }
                Box(Modifier.size(86.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).padding(6.dp)) { QrCodeImage(qr, Modifier.fillMaxSize()) }
            }
        }
    }
}

/** Carnet del socio: verlo, imprimirlo, guardarlo en PDF o mandarlo por WhatsApp. */
@Composable
fun MemberCardDialog(app: AppState, m: WashMember, onDone: () -> Unit) {
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    var card by remember { mutableStateOf<Pair<String, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(m.id) {
        if (app.bookingBaseUrl.isBlank()) app.loadBookingBase()
        runCatching { app.repo.washMemberCard(m.id) }.onSuccess { card = it }.onFailure { error = it.message }
    }
    val code = card?.first ?: ""
    val link = card?.let { app.washCardLink(it.first, it.second) }
    val qr = link ?: code
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text("Carnet de ${m.clientName.substringBefore(' ')}") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    error != null -> Text(error!!, color = AppTheme.extra.danger)
                    card == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    else -> {
                        MemberCardView(app, m, code, qr, Modifier.fillMaxWidth())
                        Text("Se escanea al llegar: el turno se abre con su placa y su plan." + if (link != null) " Con la cámara del celular abre su carnet en vivo." else "",
                            fontSize = 12.sp, color = AppTheme.extra.muted)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { app.print(Ticket.forMemberCard(app.settingsNow, m, code, qr)) }, shape = RoundedCornerShape(12.dp)) { Text("Imprimir") }
                            whatsappNumber(m.phone, app.settings.whatsappCountry)?.let { number ->
                                OutlinedButton(onClick = {
                                    val text = "Hola ${m.clientName.substringBefore(' ')}, este es tu carnet de socio de ${app.settingsNow.businessName}: " +
                                        (link?.removePrefix("https://") ?: code) + ". Muéstralo al llegar. ¡Gracias por ser socio!"
                                    val url = "https://wa.me/$number?text=" + java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
                                    if (!app.platform.openUrl(url)) app.platform.shareText(text, "Carnet")
                                }, shape = RoundedCornerShape(12.dp)) { Text("Enviar por WhatsApp") }
                            }
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val f = runCatching { app.memberCardPdf(m, code, qr) }.getOrNull()
                                    if (f == null) app.toast("No se pudo hacer el PDF") else app.openPdf(f, "Carnet ${m.clientName}")
                                }
                            }, shape = RoundedCornerShape(12.dp)) { Text("PDF") }
                        }
                    }
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = onDone) { Text("Cerrar") } },
    )
}

/** PDF del carnet, del tamaño de una tarjeta (85.6 × 54 mm). */
suspend fun AppState.memberCardPdf(m: WashMember, code: String, qr: String): java.io.File {
    val s = settingsNow
    val w = 243f
    val h = 153f
    return kotlinx.coroutines.withContext(platform.io) {
        val f = java.io.File(repo.docsDir, com.vitrinapos.ui.components.safeFileName("Carnet ${m.clientName}") + ".pdf")
        platform.writePdf(f, w, h) { c ->
            c.rect(0f, 0f, w, h, 0xFF0E7C66)
            c.rect(12f, 12f, 24f, 24f, 0xFFFFFFFF, 5f)
            c.text(24f, 28f, initials(s.businessName), 9f, bold = true, color = 0xFF0E7C66, align = PdfCanvas.TextAlign.Center)
            c.text(42f, 23f, s.businessName.take(32), 9.5f, bold = true, color = 0xFFFFFFFF)
            c.text(42f, 33f, "Carnet de socio", 7f, color = 0xFFDDEEE8)
            c.text(12f, 78f, (m.planName + if (m.washes > 0) " · ${m.washes} lavados" else " · ilimitado").uppercase().take(34), 7f, color = 0xFFDDEEE8)
            c.text(12f, 95f, m.clientName.take(26), 13f, bold = true, color = 0xFFFFFFFF)
            WashMembers.platesOf(m).take(2).forEachIndexed { i, pl ->
                val x = 12f + i * 62f
                c.rect(x, 102f, 56f, 15f, 0xFFFFFBE6, 3f)
                c.text(x + 28f, 113f, pl, 8.5f, bold = true, color = 0xFF111111, align = PdfCanvas.TextAlign.Center)
            }
            c.text(12f, 140f, "$code · ${if (m.monthly == 1L) "renueva" else "vence"} ${Time.date(m.paidUntil)}", 7f, color = 0xFFFFFFFF)
            val q = 70f
            val qx = w - 12f - q
            val qy = h - 12f - q
            c.rect(qx, qy, q, q, 0xFFFFFFFF, 5f)
            val mx = com.vitrinapos.ui.components.QrCodes.matrix(qr)
            val cell = (q - 8f) / mx.width
            for (yy in 0 until mx.height) for (xx in 0 until mx.width) if (mx[xx, yy]) c.rect(qx + 4f + xx * cell, qy + 4f + yy * cell, cell + 0.15f, cell + 0.15f, 0xFF111111)
        }
        f
    }
}

// ---------------- Avisar a todos seguidos ----------------

/** Avisos de renovación uno tras otro: abre WhatsApp con el primero y, al volver, ofrece el siguiente. */
@Composable
fun RemindAllDialog(app: AppState, queue: List<WashMember>, products: List<Product>, onDone: () -> Unit) {
    val scope = rememberSafeScope()
    var i by remember { mutableStateOf(0) }
    var opened by remember { mutableStateOf(false) }
    val m = queue.getOrNull(i)
    if (m == null) { LaunchedEffect(Unit) { app.toast("Listo: ${queue.size} ${if (queue.size == 1) "aviso" else "avisos"}"); onDone() }; return }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDone,
        title = { Text(if (opened) "¿Se lo enviaste?" else "Avisar a ${m.clientName.substringBefore(' ')} (${i + 1} de ${queue.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${m.clientName} · ${m.planName}", fontWeight = FontWeight.SemiBold)
                Text("${if (m.paidUntil < Time.now()) "Venció" else "Vence"} el ${Time.date(m.paidUntil)} · ${m.phone}", fontSize = 13.sp, color = AppTheme.extra.muted)
                Text(if (opened) "Cuando lo envíes en WhatsApp, vuelve aquí para seguir con el próximo." else "Se abre WhatsApp con el mensaje listo: solo toca enviar.", fontSize = 13.sp)
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterButton(onClick = {
                if (!opened) scope.launch { opened = app.remindMember(m, products); if (!opened) { i++ } }
                else { opened = false; i++ }
            }) { Text(if (!opened) "Abrir WhatsApp" else if (i + 1 < queue.size) "Siguiente: ${queue[i + 1].clientName.substringBefore(' ')}" else "Terminar") }
        },
        dismissButton = { TextButton(onClick = onDone) { Text("Parar") } },
    )
}

// ---------------- Reporte ----------------

/** Reporte de membresías: ingresos por planes, socios, renovaciones y lavados. */
@Composable
fun WashMembersReportScreen() {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val sym = app.settings.currencySymbol
    val scope = rememberSafeScope()
    val products by app.repo.products.collectAsState()
    val now = remember { Time.now() }
    val month = Time.startOfMonth(now)
    val periods = remember {
        val prev = Time.startOfMonth(Time.addDays(month, -1))
        listOf(
            Triple("Este mes", month, Time.addDays(Time.startOfDay(now), 1)),
            Triple("Mes pasado", prev, month),
            Triple("3 meses", Time.startOfMonth(Time.addDays(Time.startOfMonth(Time.addDays(prev, -1)), -1)), Time.addDays(Time.startOfDay(now), 1)),
        )
    }
    var period by remember { mutableStateOf(0) }
    val (label, from, to) = periods[period]
    val report by produceState<WashMembersReport?>(null, period) { value = runCatching { app.repo.washMembersReport(from, to, now) }.getOrNull() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 860.dp
        Column(Modifier.fillMaxSize()) {
            ScreenHeader("Reporte de membresías", subtitle = "$label · ${Time.date(from)} al ${Time.date(to - 1)}", onBack = { app.back() })
            Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                periods.forEachIndexed { i, p -> FlatFilterChip(selected = period == i, onClick = { period = i }, label = { Text(p.first) }) }
            }
            val r = report
            if (r == null) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return@Column }
            Column(Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(bottom = 14.dp).widthIn(max = 1100.dp).align(Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val renewBase = r.renewed + r.notRenewed.size
                val kpis = listOf(
                    Triple("Ingresos por planes", Money.format(r.income, sym), Color.Unspecified),
                    Triple("Socios al día", "${r.active}" + if (r.newMembers > 0) " (+${r.newMembers} nuevos)" else "", Color.Unspecified),
                    Triple("Renovaron", if (renewBase > 0) "${r.renewed} de $renewBase" else "${r.renewed}", ex.ok),
                    Triple("No renovaron", "${r.notRenewed.size}", if (r.notRenewed.isEmpty()) ex.muted else ex.danger),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = if (wide) 4 else 2) {
                    kpis.forEach { (k, v, c) -> AppCard(Modifier.weight(1f)) { Text(k, fontSize = 12.sp, color = ex.muted, maxLines = 1); Text(v, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c) } }
                }
                @Composable fun plansCard(mod: Modifier) = AppCard(mod) {
                    Text("Por plan", fontWeight = FontWeight.Bold)
                    if (r.plans.isEmpty()) Text("No se vendieron planes en este período.", fontSize = 13.sp, color = ex.muted)
                    val max = r.plans.maxOfOrNull { it.amount }?.coerceAtLeast(1) ?: 1
                    r.plans.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(p.name, fontSize = 14.sp); Text("${p.count} vendidos · ${Money.format(p.amount, sym)}", fontSize = 12.sp, color = ex.muted) }
                            Box(Modifier.width(140.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(ex.line)) {
                                Box(Modifier.fillMaxWidth((p.amount.toFloat() / max).coerceIn(0.03f, 1f)).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.primary))
                            }
                        }
                    }
                }
                @Composable fun washesCard(mod: Modifier) = AppCard(mod) {
                    Text("Lavados de socios", fontWeight = FontWeight.Bold)
                    listOf(
                        Triple("Lavados usados", "${r.washesUsed}", ""),
                        Triple("Valor a precio normal", Money.format(r.coveredValue, sym), "Lo que habrían pagado sin plan"),
                        Triple("Lavados por usar", "${r.pending}", "De los socios al día"),
                    ).forEach { (k, v, hint) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(k, fontSize = 14.sp); if (hint.isNotBlank()) Text(hint, fontSize = 12.sp, color = ex.muted) }
                            Text(v, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { plansCard(Modifier.weight(1f)); washesCard(Modifier.weight(1f)) }
                else { plansCard(Modifier.fillMaxWidth()); washesCard(Modifier.fillMaxWidth()) }
                AppCard(Modifier.fillMaxWidth()) {
                    Text("No renovaron", fontWeight = FontWeight.Bold)
                    if (r.notRenewed.isEmpty()) Text("Todos los que vencieron en este período renovaron. 👏", fontSize = 13.sp, color = ex.muted)
                    r.notRenewed.forEach { m ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(m.clientName, fontWeight = FontWeight.SemiBold)
                                Text("${m.planName} · venció ${Time.date(m.paidUntil)}" + if (m.remindedToday()) " · avisado hoy" else "", fontSize = 12.sp, color = ex.muted)
                            }
                            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { WashMembers.platesOf(m).take(1).forEach { PlateTag(it) } }
                            Spacer(Modifier.width(8.dp))
                            WhatsAppButton("Recordar") { scope.launch { app.remindMember(m, products) } }
                        }
                    }
                }
            }
        }
    }
}

/** Botón verde de WhatsApp. */
@Composable
fun WhatsAppButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, shape = RoundedCornerShape(10.dp), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF25D366), contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), modifier = Modifier.height(34.dp)) { Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold) }
}
