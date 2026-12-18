package com.vitrinapos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import com.vitrinapos.data.AppGraph
import com.vitrinapos.platform.DesktopPlatform
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.SquareIconButton
import com.vitrinapos.ui.screens.StatCard
import com.vitrinapos.ui.screens.TicketPreview
import com.vitrinapos.ui.theme.AppTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Propuesta (maqueta) del módulo Centro de masajes: paquetes de sesiones, uso con ticket, ficha, agenda y reportes.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.PropuestaMasajes -Dscreenshots=/carpeta
 */
class PropuestaMasajes {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, g: AppGraph, name: String, w: Int, h: Int, content: @Composable () -> Unit) =
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            val scope = rememberCoroutineScope()
            val app = remember { AppState(g, scope) }
            com.vitrinapos.ui.theme.VitrinaTheme(false) {
                CompositionLocalProvider(LocalAppState provides app) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
                }
            }
        }.use { sc ->
            var t = 0L
            repeat(20) { sc.render(t).close(); t += 50_000_000L }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }

    @Test
    fun maqueta() {
        val dir = System.getProperty("screenshots")?.let(::File)?.also { it.mkdirs() } ?: return
        System.setProperty("vitrina.dataDir", Files.createTempDirectory("masajes").toString())
        val g = AppGraph(DesktopPlatform())
        kotlinx.coroutines.runBlocking { g.repo.saveSettings(g.repo.settings.value.copy(businessName = "Spa Armonía", onboarded = true)) }
        shot(dir, g, "masajes-01-paquetes", 412, 1100) { Packages() }
        shot(dir, g, "masajes-02-cliente", 412, 1350) { ClientSpa() }
        shot(dir, g, "masajes-03-usar-sesion", 412, 1000) { ClientSpa(); UseSessionDialog() }
        shot(dir, g, "masajes-04-ticket-sesion", 412, 1000) { SessionTicket(g) }
        shot(dir, g, "masajes-05-agenda", 412, 1200) { AgendaPhone() }
        shot(dir, g, "masajes-06-reportes", 412, 1100) { SpaReports() }
        shot(dir, g, "masajes-pc-01-agenda", 1280, 800) { AgendaDesktop() }
        g.repo.close()
    }
}

private val Lilac = Color(0xFF7B61C9)
private val LilacSoft = Color(0xFFEDE7FB)

@Composable
private fun Page(title: String, subtitle: String, actions: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title, subtitle = subtitle, onBack = {}) { actions() }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

// ---------- 1. Paquetes y servicios ----------

@Composable
private fun Packages() = Page("Masajes", "Paquetes y servicios", actions = { SquareIconButton(Icons.Rounded.Add, "Nuevo", primary = true) {} }) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = true, onClick = {}, label = { Text("Paquetes") }, shape = RoundedCornerShape(10.dp))
        FilterChip(selected = false, onClick = {}, label = { Text("Servicios") }, shape = RoundedCornerShape(10.dp))
        FilterChip(selected = false, onClick = {}, label = { Text("Tarjetas de regalo") }, shape = RoundedCornerShape(10.dp))
    }
    listOf(
        PackageInfo("Relajante 60 min", 10, "15,000.00", "1,500.00 c/u · ahorra 3,000.00", "Vence 6 meses después de comprarlo", 23),
        PackageInfo("Descontracturante 60 min", 5, "9,000.00", "1,800.00 c/u · ahorra 1,000.00", "Vence en 4 meses", 11),
        PackageInfo("Piedras calientes 90 min", 4, "10,400.00", "2,600.00 c/u · ahorra 1,200.00", "Vence en 4 meses", 6),
        PackageInfo("Masaje en pareja", 2, "6,500.00", "Para 2 personas · se puede compartir", "Vence en 2 meses", 4),
        PackageInfo("Membresía mensual", 4, "5,500.00", "4 sesiones al mes · se renueva cada mes", "Las sesiones no usadas no pasan al otro mes", 15),
    ).forEach { PackageCard(it) }
    Text("Al vender un paquete, el cliente paga una sola vez (de contado, a crédito o con tarjeta de regalo) y las sesiones quedan en su ficha.",
        fontSize = 12.sp, color = AppTheme.extra.muted)
}

private class PackageInfo(val name: String, val sessions: Int, val price: String, val detail: String, val rule: String, val active: Int)

@Composable
private fun PackageCard(p: PackageInfo) = AppCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(LilacSoft), contentAlignment = Alignment.Center) {
            Text("${p.sessions}", color = Lilac, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, fontWeight = FontWeight.Bold)
            Text("${p.sessions} sesiones · ${p.detail}", fontSize = 12.sp, color = AppTheme.extra.muted)
            Text(p.rule, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("$${p.price}", fontWeight = FontWeight.Bold)
            Pill("${p.active} activos", Lilac, LilacSoft)
        }
    }
}

// ---------- 2. Ficha del cliente ----------

@Composable
private fun ClientSpa() = Page("Laura Méndez", "829-555-0172 · Cliente desde 03/2026") {
    AppCard(color = AppTheme.extra.warnSoft) {
        Row {
            Icon(Icons.Rounded.WarningAmber, null, tint = AppTheme.extra.warn)
            Spacer(Modifier.width(8.dp))
            Column {
                Text("Antes de empezar", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
                Text("Alergia al aceite de almendra · Hernia lumbar: evitar presión fuerte en la espalda baja · Prefiere presión media y música suave.", fontSize = 13.sp)
            }
        }
    }
    SectionTitle("Paquetes")
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Relajante 60 min", fontWeight = FontWeight.Bold)
                Text("Comprado 12/10/2026 · vence 12/04/2027", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("7", fontWeight = FontWeight.Bold, fontSize = 30.sp, color = Lilac)
                Text("disponibles", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(progress = { 0.3f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)), color = Lilac, trackColor = LilacSoft)
        Text("3 usadas de 10", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {}, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) { Text("Usar 1 sesión") }
            OutlinedButton(onClick = {}, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(14.dp)) {
                Icon(Icons.Rounded.CalendarMonth, null); Spacer(Modifier.width(6.dp)); Text("Agendar")
            }
        }
    }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Piedras calientes 90 min", fontWeight = FontWeight.Bold)
                Text("4 de 4 usadas · terminó el 20/11/2026", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Pill("Agotado", AppTheme.extra.muted, MaterialTheme.colorScheme.surfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("Comprar otro igual · $10,400.00") }
    }
    SectionTitle("Sesiones")
    AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        listOf(
            Triple("Hoy 10:00 a. m.", "Relajante 60 min · sesión 3 de 10", "Ana · Cabina 2"),
            Triple("15/11/2026 4:30 p. m.", "Relajante 60 min · sesión 2 de 10", "Ana · Cabina 2"),
            Triple("20/11/2026 9:00 a. m.", "Piedras calientes · sesión 4 de 4", "Carlos · Cabina 1"),
            Triple("01/11/2026 11:00 a. m.", "Relajante 60 min · sesión 1 de 10", "Ana · Cabina 3"),
        ).forEachIndexed { i, (w, what, who) ->
            if (i > 0) com.vitrinapos.ui.components.Divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(what, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("$w · $who", fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                TextButton(onClick = {}) { Text("Ticket", fontSize = 12.sp) }
            }
        }
    }
}

// ---------- 3. Usar una sesión ----------

@Composable
private fun UseSessionDialog() = AlertDialog(
    onDismissRequest = {},
    title = { Text("Usar 1 sesión") },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Laura Méndez · Relajante 60 min", fontWeight = FontWeight.SemiBold)
            Text("Le quedan 7. Después de esta: 6.", fontSize = 13.sp, color = AppTheme.extra.muted)
            Text("Terapeuta", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Ana" to true, "Carlos" to false, "Rosa" to false).forEach { (n, sel) ->
                    FilterChip(selected = sel, onClick = {}, label = { Text(n) }, shape = RoundedCornerShape(10.dp))
                }
            }
            Text("Cabina", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("1", "2", "3").forEach { n -> FilterChip(selected = n == "2", onClick = {}, label = { Text("Cabina $n") }, shape = RoundedCornerShape(10.dp)) }
            }
            com.vitrinapos.ui.components.TextInput("Presión media, aceite de lavanda", {}, "Nota de la sesión")
        }
    },
    confirmButton = { Button(onClick = {}) { Text("Usar e imprimir ticket") } },
    dismissButton = { TextButton(onClick = {}) { Text("Cancelar") } },
)

// ---------- 4. Ticket de la sesión ----------

@Composable
private fun SessionTicket(g: AppGraph) {
    val s = g.repo.settings.value
    val t = Ticket.of(s).apply {
        center("Spa Armonía", Ticket.Style.Big)
        center("Av. Sarasota #45 · 809-555-0100")
        separator('=')
        title("COMPROBANTE DE SESIÓN")
        pair("29/11/2026", "10:00 a. m.")
        left("Cliente: Laura Méndez")
        left("Terapeuta: Ana · Cabina 2")
        separator()
        left("Relajante 60 min", Ticket.Style.Bold)
        pair("Sesión de hoy", "3 de 10")
        separator()
        pair("SESIONES USADAS", "3", Ticket.Style.Bold)
        pair("SESIONES DISPONIBLES", "7", Ticket.Style.Bold)
        pair("Paquete vence", "12/04/2027")
        separator('=')
        blank(); blank()
        center("______________________________")
        center("Firma del cliente")
        blank()
        center("¡Gracias por visitarnos!")
    }
    Page("Ticket de la sesión", "Se imprime al usar la sesión") {
        Surface(shape = RoundedCornerShape(8.dp), color = Color.White, shadowElevation = 2.dp, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            TicketPreview(t, Modifier.padding(horizontal = 14.dp, vertical = 16.dp))
        }
        Text("También se puede enviar por WhatsApp. Cuando le queda 1 sesión, el ticket lo avisa y sugiere renovar.",
            fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

// ---------- 5. Agenda ----------

private class Appt(val time: String, val client: String, val what: String, val who: String, val room: String, val state: String, val pack: String)

private val appts = listOf(
    Appt("9:00", "Juan Pérez", "Descontracturante 60", "Carlos", "Cabina 1", "Terminada", "Paquete · quedan 2"),
    Appt("10:00", "Laura Méndez", "Relajante 60", "Ana", "Cabina 2", "En cabina", "Paquete · quedan 7"),
    Appt("10:30", "Pedro Rosario", "Piedras calientes 90", "Rosa", "Cabina 3", "Llegó", "Paga al terminar"),
    Appt("11:30", "Carmen y Luis Díaz", "Masaje en pareja", "Ana y Carlos", "Cabina doble", "Confirmada", "Paquete · quedan 1"),
    Appt("2:00", "María Gómez", "Relajante 60", "Rosa", "Cabina 2", "Sin confirmar", "Membresía · quedan 3"),
    Appt("4:30", "José Martínez", "Reflexología 45", "Carlos", "Cabina 1", "No vino", "Paga al terminar"),
)

@Composable
private fun stateColors(state: String): Pair<Color, Color> {
    val ex = AppTheme.extra
    return when (state) {
        "Terminada" -> ex.muted to MaterialTheme.colorScheme.surfaceVariant
        "En cabina" -> Lilac to LilacSoft
        "Llegó" -> ex.ok to ex.okSoft
        "No vino" -> ex.danger to ex.dangerSoft
        "Sin confirmar" -> ex.warn to ex.warnSoft
        else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
    }
}

@Composable
private fun AgendaPhone() = Page("Agenda", "Sábado 29 de noviembre", actions = { SquareIconButton(Icons.Rounded.Add, "Nueva cita", primary = true) {} }) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Todos" to true, "Ana" to false, "Carlos" to false, "Rosa" to false).forEach { (n, sel) ->
            FilterChip(selected = sel, onClick = {}, label = { Text(n) }, shape = RoundedCornerShape(10.dp))
        }
    }
    appts.forEach { a ->
        val (fg, bg) = stateColors(a.state)
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(52.dp)) {
                    Text(a.time, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(if (a.time.startsWith("9") || a.time.startsWith("1")) "a. m." else "p. m.", fontSize = 11.sp, color = AppTheme.extra.muted)
                }
                Box(Modifier.width(3.dp).height(48.dp).background(fg, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.client, fontWeight = FontWeight.Bold)
                    Text("${a.what} · ${a.who} · ${a.room}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    Text(a.pack, fontSize = 12.sp, color = Lilac, fontWeight = FontWeight.SemiBold)
                }
                Pill(a.state, fg, bg)
            }
        }
    }
    Text("Recordatorio automático por WhatsApp el día antes. Al marcar “Llegó” y “Terminada”, la sesión del paquete se usa sola y sale el ticket.",
        fontSize = 12.sp, color = AppTheme.extra.muted)
}

@Composable
private fun AgendaDesktop() {
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(220.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Rounded.Spa, null, tint = Lilac); Spacer(Modifier.width(8.dp)); Text("Spa Armonía", fontWeight = FontWeight.Bold) }
            listOf("Inicio", "Vender", "Agenda", "Clientes", "Paquetes", "Terapeutas", "Reportes", "Caja").forEach { n ->
                Text(n, fontWeight = if (n == "Agenda") FontWeight.Bold else FontWeight.Normal, color = if (n == "Agenda") Lilac else AppTheme.extra.muted)
            }
        }
        Column(Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Agenda", fontWeight = FontWeight.Bold, fontSize = 24.sp)
                    Text("Sábado 29 de noviembre · 6 citas · 2 cabinas libres ahora", color = AppTheme.extra.muted)
                }
                Button(onClick = {}, shape = RoundedCornerShape(12.dp)) { Text("+ Nueva cita") }
            }
            val people = listOf("Ana", "Carlos", "Rosa")
            val hours = listOf("9:00", "10:00", "11:00", "12:00", "1:00", "2:00", "3:00", "4:00", "5:00")
            Row(Modifier.fillMaxWidth()) {
                Spacer(Modifier.width(60.dp))
                people.forEach { p -> Row(Modifier.weight(1f).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) { Avatar(p, 30.dp); Spacer(Modifier.width(8.dp)); Text(p, fontWeight = FontWeight.Bold) } }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                Column(Modifier.fillMaxSize()) {
                    hours.forEach { h ->
                        Row(Modifier.weight(1f).fillMaxWidth().border(0.5.dp, AppTheme.extra.muted.copy(alpha = 0.15f))) {
                            Text(h, Modifier.width(60.dp).padding(6.dp), fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                    }
                }
                // Citas por terapeuta: (columna, inicio en horas desde 9, duración en horas)
                val blocks = listOf(
                    Triple(1, 0f to 1f, appts[0]), Triple(0, 1f to 1f, appts[1]), Triple(2, 1.5f to 1.5f, appts[2]),
                    Triple(0, 2.5f to 1f, appts[3]), Triple(1, 2.5f to 1f, appts[3]), Triple(2, 5f to 1f, appts[4]), Triple(1, 7.5f to 0.75f, appts[5]),
                )
                BoxWithConstraints(Modifier.fillMaxSize().padding(start = 60.dp)) {
                    val colW = maxWidth / 3
                    val rowH = maxHeight / hours.size
                    blocks.forEach { (col, span, a) ->
                        val (fg, bg) = stateColors(a.state)
                        Column(
                            Modifier.offset(x = colW * col + 4.dp, y = rowH * span.first + 2.dp).width(colW - 8.dp).height(rowH * span.second - 4.dp)
                                .clip(RoundedCornerShape(10.dp)).background(bg).border(1.dp, fg.copy(alpha = 0.4f), RoundedCornerShape(10.dp)).padding(8.dp),
                        ) {
                            Text("${a.time} · ${a.client}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = fg, maxLines = 1)
                            Text("${a.what} · ${a.room}", fontSize = 11.sp, maxLines = 1)
                            Text(a.pack, fontSize = 11.sp, color = AppTheme.extra.muted, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

// ---------- 6. Reportes ----------

@Composable
private fun SpaReports() = Page("Reportes del spa", "Noviembre 2026") {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatCard("Sesiones dadas", "286", Modifier.weight(1f), accent = true)
        StatCard("Paquetes vendidos", "41", Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        StatCard("Cobrado", "$412,600.00", Modifier.weight(1f))
        StatCard("Ocupación cabinas", "78 %", Modifier.weight(1f))
    }
    AppCard(color = LilacSoft) {
        Text("Sesiones prepagadas por dar", fontWeight = FontWeight.Bold, color = Lilac)
        Text("$184,500.00", fontWeight = FontWeight.Bold, fontSize = 26.sp, color = Lilac)
        Text("123 sesiones que los clientes ya pagaron. 18 vencen este mes: avísales para que las usen.", fontSize = 13.sp)
    }
    SectionTitle("Terapeutas")
    AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
        listOf(Triple("Ana", "112 sesiones · 4.9 ★", "Comisión $16,800.00"), Triple("Carlos", "98 sesiones · 4.8 ★", "Comisión $14,700.00"), Triple("Rosa", "76 sesiones · 4.9 ★", "Comisión $11,400.00"))
            .forEachIndexed { i, (n, d, c) ->
                if (i > 0) com.vitrinapos.ui.components.Divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(n, 36.dp); Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Text(n, fontWeight = FontWeight.SemiBold); Text(d, fontSize = 12.sp, color = AppTheme.extra.muted) }
                    Text(c, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
    }
    SectionTitle("Para renovar")
    AppCard {
        Text("9 clientes con 1 sesión o menos", fontWeight = FontWeight.Bold)
        Text("Laura Méndez, Juan Pérez, Carmen Díaz y 6 más. Toca para enviarles la oferta de renovación por WhatsApp.", fontSize = 13.sp, color = AppTheme.extra.muted)
    }
}
