package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.waTemplates
import com.vitrinapos.Screen
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.net.WaAccountReq
import com.vitrinapos.net.WaStatus
import com.vitrinapos.net.WaTemplateInfo
import com.vitrinapos.ui.components.CopyIcon
import com.vitrinapos.ui.components.DotChip
import com.vitrinapos.ui.components.FiadoColors
import com.vitrinapos.ui.components.FiadoPanel
import com.vitrinapos.ui.components.FitText
import com.vitrinapos.ui.components.HeroStat
import com.vitrinapos.ui.components.HeroStatTile
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch

// ================= WhatsApp automático (Configuración → Mensajes; maqueta aprobada) =================
// Arriba la tarjeta verde con el estado (el número, los mensajes del mes y su costo aproximado); a la izquierda "Conectar con
// Meta (una sola vez)" con sus 3 pasos y los datos que se pegan; a la derecha "Mensajes que se mandan solos" (las plantillas
// con su estado en Meta y su interruptor). En el celular, uno debajo del otro. Lo hace la nube: aquí solo se pide y se ve.

/** Para las capturas y las pruebas: el estado que se muestra sin preguntarle a la nube. */
object WhatsAppPreview {
    var status: WaStatus? = null
    /** Como si el negocio estuviera en la nube (sin la nube de verdad). */
    var cloud: Boolean = false
    fun reset() { status = null; cloud = false }
}

/**
 * Lo que se sabe sin la nube (lo público que bajó a este equipo). Solo las plantillas que le aplican al negocio ([applying]: la
 * regla única; un spa ve las de citas, no las de cuotas ni la del taller).
 */
private fun statusOf(p: WhatsAppAuto.Public, applying: List<WhatsAppAuto.Tpl>) = WaStatus(
    on = p.on, number = p.number, name = p.name, check = p.check, rate = p.rate, cost = WhatsAppAuto.cost(0, p.rate),
    templates = applying.map { t -> WaTemplateInfo(t.key, t.title, t.preview, p.tpl(t).on, p.tpl(t).status) },
)

private object WaColors {
    val bright = Color(0xFF25D366)
    val deep = Color(0xFF0E7A4E)
}

/** El color de cada estado de una plantilla (texto y fondo). */
@Composable
private fun tplColors(status: String): Pair<Color, Color> {
    val dark = AppTheme.extra.isDark
    fun soft(c: Color, light: Color) = if (dark) c.copy(alpha = 0.22f) else light
    fun ink(c: Color) = if (dark) androidx.compose.ui.graphics.lerp(c, Color.White, 0.45f) else c
    return when (status) {
        WhatsAppAuto.APPROVED -> ink(FiadoColors.green) to soft(FiadoColors.green, FiadoColors.greenSoft)
        WhatsAppAuto.PENDING -> ink(FiadoColors.amber) to soft(FiadoColors.amber, FiadoColors.amberSoft)
        WhatsAppAuto.REJECTED, WhatsAppAuto.PAUSED -> ink(FiadoColors.red) to soft(FiadoColors.red, FiadoColors.redSoft)
        else -> ink(FiadoColors.gray) to soft(FiadoColors.gray, FiadoColors.graySoft)
    }
}

@Composable
fun WhatsAppSettingsScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val cloud = app.graph.cloud
    val inCloud = cloud != null || WhatsAppPreview.cloud
    val pub by app.repo.waConf.collectAsState()
    val applying = app.waTemplates(app.settings)
    val keys = applying.map { it.key }.toSet()
    // Lo que diga la nube (o una captura) también pasa por la regla: nunca sale una plantilla que no le aplica.
    fun only(s: WaStatus) = s.copy(templates = s.templates.filter { it.key in keys })
    var st by remember { mutableStateOf(only(WhatsAppPreview.status ?: statusOf(pub, applying))) }
    var phoneId by remember { mutableStateOf(st.phoneNumberId) }
    var wabaId by remember { mutableStateOf(st.wabaId) }
    var token by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var changeToken by remember { mutableStateOf(false) }
    var changeSecret by remember { mutableStateOf(false) }
    var rate by remember { mutableStateOf(st.rate.toString()) }
    var busy by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    fun take(s: WaStatus) {
        st = only(s); phoneId = s.phoneNumberId.ifBlank { phoneId }; wabaId = s.wabaId.ifBlank { wabaId }; rate = s.rate.toString()
        token = ""; secret = ""; changeToken = false; changeSecret = false
    }
    LaunchedEffect(Unit) {
        if (WhatsAppPreview.status != null || cloud == null) return@LaunchedEffect
        runCatching { cloud.waStatus() }.onSuccess { s ->
            take(s)
            // Si alguna plantilla está en revisión, se pregunta a Meta cómo va (sin molestar si falla).
            if (s.on && s.templates.any { it.status == WhatsAppAuto.PENDING }) runCatching { cloud.waRefreshTemplates() }.onSuccess { take(it) }
        }
    }
    fun run(ok: String, block: suspend () -> WaStatus) {
        if (cloud == null) { app.toast("WhatsApp automático funciona con la nube"); return }
        if (busy) return
        busy = true
        scope.launch {
            runCatching { block() }.onSuccess { take(it); app.toast(ok) }.onFailure { app.toast(it.message ?: "No se pudo") }
            busy = false
        }
    }
    fun save() = run(if (st.on) "Guardado" else "¡Conectado! Ahora crea las plantillas en Meta") {
        cloud!!.waSave(WaAccountReq(phoneId.trim(), wabaId.trim(), token.trim(), secret.trim(), rate.replace(',', '.').toDoubleOrNull()))
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("WhatsApp automático", subtitle = "Configuración · Mensajes", onBack = { app.back() })
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            Column(
                Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = if (wide) 20.dp else 14.dp, vertical = 6.dp)
                    .widthIn(max = 1180.dp).align(Alignment.TopCenter).testTag("whatsapp-automatico"),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                WaHero(st, phone = !wide)
                if (!inCloud) FiadoPanel(Modifier.fillMaxWidth().testTag("whatsapp-sin-nube")) {
                    Text("Funciona con la nube", fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    Text("Los mensajes salen del servidor aunque tus equipos estén apagados. Conecta el negocio en Configuración → Equipos y nube para usarlo.",
                        fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                if (st.check.isNotBlank()) FiadoPanel(Modifier.fillMaxWidth().testTag("whatsapp-revisar")) {
                    Text("⚠️ ${st.check}", fontWeight = FontWeight.ExtraBold, fontSize = 14.sp, color = FiadoColors.red)
                    Text("Pega una clave nueva y toca Guardar. Mientras tanto, \"Recordar\" abre WhatsApp con el mensaje listo.", fontSize = 13.sp, color = AppTheme.extra.muted)
                }
                val connect: @Composable (Modifier) -> Unit = { m ->
                    ConnectPanel(st, inCloud, busy, phoneId, { phoneId = it }, wabaId, { wabaId = it }, token, { token = it }, changeToken, { changeToken = true },
                        secret, { secret = it }, changeSecret, { changeSecret = true }, rate, { rate = it }, m, onTest = { testing = true }, onSave = ::save)
                }
                val templates: @Composable (Modifier) -> Unit = { m ->
                    TemplatesPanel(st, inCloud && !busy, m,
                        onToggle = { k, on -> run(if (on) "Encendido" else "Apagado") { cloud!!.waTemplate(k, on) } },
                        onCreate = { run("Listo: Meta las revisa (casi siempre en minutos)") { cloud!!.waCreateTemplates() } },
                        onRefresh = { run("Estados al día") { cloud!!.waRefreshTemplates() } })
                }
                if (wide) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { connect(Modifier.weight(1f)); templates(Modifier.weight(1f)) }
                else { connect(Modifier.fillMaxWidth()); templates(Modifier.fillMaxWidth()) }
                if (st.on && st.webhookUrl.isNotBlank()) WebhookPanel(st, Modifier.fillMaxWidth()) { removing = true }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
    if (testing) WaTestDialog(app.settingsNow.phone, onDismiss = { testing = false }) { to ->
        testing = false
        val c = cloud ?: return@WaTestDialog
        scope.launch { runCatching { c.waTest(to) }.onSuccess { app.toast(it.message) }.onFailure { app.toast(it.message ?: "No se pudo") } }
    }
    if (removing) com.vitrinapos.ui.components.ConfirmDialog("Quitar la conexión",
        "Los avisos dejan de salir solos y la clave se borra de la nube. \"Recordar\" sigue abriendo WhatsApp con el mensaje listo.", "Quitar",
        onConfirm = { removing = false; run("WhatsApp automático desconectado") { cloud!!.waRemove() } }, onDismiss = { removing = false }, destructive = true)
}

/** La tarjeta verde de arriba: el estado, y conectado, el número, los mensajes del mes y el costo aproximado. */
@Composable
private fun WaHero(st: WaStatus, phone: Boolean) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).drawBehind {
            drawRect(Brush.linearGradient(listOf(WaColors.deep, Color(0xFF16A05A), WaColors.bright), start = Offset(0f, size.height), end = Offset(size.width, 0f)))
            drawCircle(Color.White.copy(alpha = 0.06f), radius = 140.dp.toPx(), center = Offset(size.width - 60.dp.toPx(), size.height + 50.dp.toPx()))
        }.padding(horizontal = if (phone) 18.dp else 24.dp, vertical = if (phone) 18.dp else 22.dp).testTag("whatsapp-hero"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("💬", fontSize = if (phone) 30.sp else 32.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("WhatsApp automático", color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = if (phone) 22.sp else 25.sp, lineHeight = 26.sp)
                Text("Los avisos salen solos, sin tocar \"enviar\"", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
            }
            Spacer(Modifier.width(8.dp))
            val on = st.on && st.check.isBlank()
            Row(Modifier.clip(RoundedCornerShape(99.dp)).background(if (on) Color.White.copy(alpha = 0.95f) else Color.Transparent)
                .border(1.5.dp, Color.White.copy(alpha = if (on) 0f else 0.7f), RoundedCornerShape(99.dp)).padding(horizontal = 11.dp, vertical = 4.dp).testTag("whatsapp-estado"),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).let { m -> if (on) m.background(WaColors.deep) else m.border(1.5.dp, Color.White, CircleShape) })
                Spacer(Modifier.width(6.dp))
                Text(when { on -> "Conectado"; st.on -> "Revisar"; else -> "Sin conectar" }, color = if (on) WaColors.deep else Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 12.5.sp, maxLines = 1)
            }
        }
        if (st.on) {
            Spacer(Modifier.height(14.dp))
            val stats = listOf(HeroStat("Número", st.number.removePrefix("+1 ").ifBlank { "—" }, tag = "wa-numero"),
                HeroStat("Este mes", "${st.month} ${if (st.month == 1) "mensaje" else "mensajes"}", tag = "wa-mes"), HeroStat("Costo aprox.", st.cost, tag = "wa-costo"))
            if (phone) {
                HeroStatTile(stats[0], Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { HeroStatTile(stats[1], Modifier.weight(1f)); HeroStatTile(stats[2], Modifier.weight(1f)) }
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { stats.forEach { HeroStatTile(it, Modifier.weight(1f)) } }
        }
    }
}

/** Un paso de la guía: ✓ verde si ya está, o su número. */
@Composable
private fun StepRow(n: Int, done: Boolean, text: androidx.compose.ui.text.AnnotatedString, content: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(if (done) FiadoColors.green else if (AppTheme.extra.isDark) Color.White.copy(alpha = 0.1f) else FiadoColors.greenSoft),
            contentAlignment = Alignment.Center) {
            Text(if (done) "✓" else "$n", color = if (done) Color.White else FiadoColors.green, fontWeight = FontWeight.Black, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp))
            content()
        }
    }
}

private fun bold(vararg parts: Pair<String, Boolean>) = buildAnnotatedString {
    parts.forEach { (t, b) -> if (b) withStyle(SpanStyle(fontWeight = FontWeight.ExtraBold)) { append(t) } else append(t) }
}

/** Un dato guardado que no se muestra ("Guardada •••••••• · Cambiar"): al tocarlo, se escribe uno nuevo. */
@Composable
private fun SavedSecret(label: String, tag: String, onChange: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp))
        .background(MaterialTheme.colorScheme.surface).clickable(onClick = onChange).padding(horizontal = 14.dp, vertical = 9.dp).testTag(tag)) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
        Text(bold("Guardada •••••••• · " to true, "Cambiar" to true), fontSize = 15.sp)
    }
}

@Composable
private fun ConnectPanel(
    st: WaStatus, inCloud: Boolean, busy: Boolean,
    phoneId: String, onPhoneId: (String) -> Unit, wabaId: String, onWabaId: (String) -> Unit,
    token: String, onToken: (String) -> Unit, changeToken: Boolean, onChangeToken: () -> Unit,
    secret: String, onSecret: (String) -> Unit, changeSecret: Boolean, onChangeSecret: () -> Unit,
    rate: String, onRate: (String) -> Unit, modifier: Modifier, onTest: () -> Unit, onSave: () -> Unit,
) {
    val started = st.on || phoneId.isNotBlank()
    FiadoPanel(modifier.testTag("whatsapp-conectar")) {
        Text("Conectar con Meta (una sola vez)", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        StepRow(1, started, bold("Crea tu cuenta en " to false, "Meta Business" to true, " y verifica el negocio con el RNC." to false))
        com.vitrinapos.ui.components.Divider()
        StepRow(2, started, bold("Agrega un " to false, "número nuevo" to true, " para los avisos y su nombre (\"${LocalAppState.current.settingsNow.businessName.ifBlank { "Tu negocio" }}\")." to false))
        com.vitrinapos.ui.components.Divider()
        StepRow(3, st.on, bold("Copia aquí los datos que te da Meta " to false, "(WhatsApp → Configuración de la API)" to false, ":" to false)) {
            TextInput(phoneId, { onPhoneId(it.filter(Char::isDigit).take(30)) }, "Phone number ID", Modifier.fillMaxWidth().testTag("wa-phone-id"),
                keyboard = KeyboardType.Number)
            TextInput(wabaId, { onWabaId(it.filter(Char::isDigit).take(30)) }, "WhatsApp Business Account ID", Modifier.fillMaxWidth().testTag("wa-waba-id"),
                keyboard = KeyboardType.Number)
            if (st.tokenSaved && !changeToken) SavedSecret("Clave de acceso (token)", "wa-token-guardada", onChangeToken)
            else TextInput(token, { onToken(it.trim()) }, "Clave de acceso (token)", Modifier.fillMaxWidth().testTag("wa-token"))
            Text("🔒 La clave se guarda cifrada y nunca se vuelve a mostrar.", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        com.vitrinapos.ui.components.Divider()
        Spacer(Modifier.height(6.dp))
        // Lo opcional: la clave secreta de la app (para comprobar los avisos de Meta) y el precio de cada mensaje.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val secretField: @Composable (Modifier) -> Unit = { m ->
                Box(m) {
                    if (st.appSecretSaved && !changeSecret) SavedSecret("App secret (opcional)", "wa-secreto-guardado", onChangeSecret)
                    else TextInput(secret, { onSecret(it.trim()) }, "App secret (opcional)", Modifier.fillMaxWidth().testTag("wa-secreto"))
                }
            }
            val rateField: @Composable (Modifier) -> Unit = { m ->
                TextInput(rate, { onRate(it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(7)) }, "US$ por mensaje", m.testTag("wa-precio"), keyboard = KeyboardType.Decimal)
            }
            // En el celular, uno debajo del otro.
            if (maxWidth < 440.dp) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { secretField(Modifier.fillMaxWidth()); rateField(Modifier.fillMaxWidth()) }
            else Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) { secretField(Modifier.weight(1.4f)); rateField(Modifier.weight(1f)) }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onTest, enabled = st.on && inCloud && !busy, modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("wa-probar"),
                shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, AppTheme.extra.line)) {
                Text("📲 Probar: mandarme un mensaje", fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface)
            }
            Button(onClick = onSave, enabled = inCloud && !busy && phoneId.length >= 5 && wabaId.length >= 5 && (st.tokenSaved || token.length >= 20),
                modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("wa-guardar"), shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) {
                Text(if (busy) "Guardando…" else "Guardar", fontWeight = FontWeight.Black)
            }
        }
    }
}

@Composable
private fun TemplatesPanel(st: WaStatus, enabled: Boolean, modifier: Modifier, onToggle: (String, Boolean) -> Unit, onCreate: () -> Unit, onRefresh: () -> Unit) {
    FiadoPanel(modifier.testTag("whatsapp-plantillas")) {
        Text("Mensajes que se mandan solos", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Spacer(Modifier.height(4.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // En el celular la etiqueta va debajo del texto (así el título no se parte).
            val narrow = maxWidth < 440.dp
            Column {
                st.templates.forEachIndexed { i, t ->
                    if (i > 0) com.vitrinapos.ui.components.Divider()
                    val (fg, bg) = tplColors(t.status)
                    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp).testTag("plantilla-${t.key}"), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.title, fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
                            Text(t.preview, fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
                            if (t.note.isNotBlank()) Text(t.note, fontSize = 11.5.sp, color = FiadoColors.amber, fontWeight = FontWeight.Bold)
                            if (narrow) DotChip(WhatsAppAuto.statusLabel(t.status), fg, bg, Modifier.padding(top = 5.dp).testTag("estado-${t.key}"))
                        }
                        Spacer(Modifier.width(10.dp))
                        if (!narrow) { DotChip(WhatsAppAuto.statusLabel(t.status), fg, bg, Modifier.testTag("estado-${t.key}")); Spacer(Modifier.width(10.dp)) }
                        Switch(t.on, { onToggle(t.key, it) }, enabled = enabled && st.on, modifier = Modifier.testTag("switch-${t.key}"),
                            colors = SwitchDefaults.colors(checkedTrackColor = FiadoColors.green))
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        val created = st.templates.any { it.status != WhatsAppAuto.NONE }
        val missing = st.templates.any { it.status == WhatsAppAuto.NONE || it.status == WhatsAppAuto.REJECTED }
        if (!created || missing) OutlinedButton(onClick = onCreate, enabled = enabled && st.on, modifier = Modifier.fillMaxWidth().height(48.dp).testTag("wa-crear-plantillas"),
            shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, AppTheme.extra.line)) {
            Text("✨ Crear las plantillas en Meta", fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
        }
        if (created) TextButton(onClick = onRefresh, enabled = enabled && st.on, modifier = Modifier.align(Alignment.CenterHorizontally).testTag("wa-revisar-plantillas")) {
            Text("↻ Ver cómo van en Meta", fontWeight = FontWeight.Bold, color = FiadoColors.green)
        }
        Spacer(Modifier.height(4.dp))
        Text("Solo a clientes que aceptaron. Si un cliente no aceptó o WhatsApp no está conectado, el botón \"Recordar\" abre WhatsApp con el mensaje listo, como ahora.",
            fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
    }
}

/** Los avisos de entregado y leído: la dirección y la clave de verificación que se pegan en Meta, y quitar la conexión. */
@Composable
private fun WebhookPanel(st: WaStatus, modifier: Modifier, onRemove: () -> Unit) {
    FiadoPanel(modifier.testTag("whatsapp-webhook")) {
        Text("Avisos de entregado y leído", fontWeight = FontWeight.ExtraBold, fontSize = 16.sp)
        Text("En Meta (WhatsApp → Configuración → Webhook) pega esta dirección y la clave de verificación, y suscríbete a \"messages\". Así ves si cada mensaje llegó o se leyó, y si un cliente responde BAJA deja de recibir avisos.",
            fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 17.sp)
        Spacer(Modifier.height(8.dp))
        listOf("Dirección (Callback URL)" to st.webhookUrl, "Clave de verificación (Verify token)" to st.verifyToken).forEach { (label, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, AppTheme.extra.line, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, fontSize = 11.5.sp, color = AppTheme.extra.muted)
                    FitText(value, 13.5.sp, fontWeight = FontWeight.Bold, minSize = 9.sp)
                }
                CopyIcon(value, "Copiado")
            }
        }
        if (!st.appSecretSaved) Text("Consejo: guarda también la clave secreta de la app para que la nube compruebe que los avisos vienen de Meta.",
            fontSize = 12.sp, color = FiadoColors.amber, modifier = Modifier.padding(top = 4.dp))
        TextButton(onClick = onRemove, modifier = Modifier.align(Alignment.End).testTag("wa-quitar")) { Text("Quitar la conexión", color = FiadoColors.red, fontWeight = FontWeight.Bold) }
    }
}

/** "Probar: mandarme un mensaje": a qué número (el del negocio, de entrada). */
@Composable
private fun WaTestDialog(phone: String, onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var to by remember { mutableStateOf(phone) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Probar WhatsApp automático") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Te llega el mensaje de prueba de Meta (\"Hello World\") desde tu número de WhatsApp Business.", fontSize = 13.sp, color = AppTheme.extra.muted)
                TextInput(to, { to = it }, "Tu celular", Modifier.fillMaxWidth().testTag("wa-probar-numero"), keyboard = KeyboardType.Phone)
            }
        },
        confirmButton = {
            Button(onClick = { onSend(to.trim()) }, enabled = to.count { it.isDigit() } >= 7,
                colors = ButtonDefaults.buttonColors(containerColor = FiadoColors.green, contentColor = Color.White)) { Text("📲 Mandar", fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ================= El permiso del cliente =================

/** "Acepta recibir avisos por WhatsApp" (en el nuevo fiado y en la ficha del cliente). */
@Composable
fun WaOptInBox(checked: Boolean, modifier: Modifier = Modifier, what: String = "Recordatorios de cuotas y recibos", onChange: (Boolean) -> Unit) {
    val g = FiadoColors.green
    val dark = AppTheme.extra.isDark
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (checked) (if (dark) g.copy(alpha = 0.16f) else Color(0xFFF1FAF7)) else MaterialTheme.colorScheme.surface)
        .border(1.dp, if (checked) g.copy(alpha = 0.45f) else AppTheme.extra.line, RoundedCornerShape(16.dp)).clickable { onChange(!checked) }
        .padding(horizontal = 14.dp, vertical = 12.dp).testTag("acepta-whatsapp"), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 1.dp).size(24.dp).clip(RoundedCornerShape(7.dp)).background(if (checked) g else Color.Transparent)
            .border(2.dp, if (checked) g else AppTheme.extra.muted.copy(alpha = 0.6f), RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
            if (checked) Text("✓", color = Color.White, fontWeight = FontWeight.Black, fontSize = 14.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Acepta recibir avisos por WhatsApp", fontWeight = FontWeight.ExtraBold, fontSize = 14.5.sp)
            Text("$what. Puede darse de baja cuando quiera.", fontSize = 12.5.sp, color = AppTheme.extra.muted, lineHeight = 16.sp)
        }
    }
}

/** Una fila de Configuración de los fiados: cómo está el WhatsApp automático y el atajo a su pantalla. */
@Composable
fun WaAutoRow(modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val p by app.repo.waConf.collectAsState()
    val ready = WhatsAppAuto.ready(p, WhatsAppAuto.Tpl.REMINDER)
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { app.open(Screen.WhatsAppSettings) }.padding(vertical = 6.dp).testTag("fila-whatsapp-automatico"),
        verticalAlignment = Alignment.CenterVertically) {
        Text("💬", fontSize = 16.sp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text("WhatsApp automático", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(when { ready -> "Encendido: los recordatorios salen solos a quien aceptó"; p.on -> "Conectado: falta aprobar o encender las plantillas"; else -> "Sin conectar: \"Recordar\" abre WhatsApp" },
                fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        Text("›", fontSize = 20.sp, color = AppTheme.extra.muted)
    }
}
