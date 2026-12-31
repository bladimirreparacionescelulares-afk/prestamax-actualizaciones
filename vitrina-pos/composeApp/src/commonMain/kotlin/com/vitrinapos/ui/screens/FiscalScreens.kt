package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CertCopy
import com.vitrinapos.data.CloudCert
import com.vitrinapos.data.EcfStatus
import com.vitrinapos.data.EcfVoidReason
import com.vitrinapos.data.EcfVoidStatus
import com.vitrinapos.data.Fiscal
import com.vitrinapos.data.FiscalSteps
import com.vitrinapos.data.inEnv
import com.vitrinapos.data.Money
import com.vitrinapos.data.NetRole
import com.vitrinapos.data.Time
import com.vitrinapos.fiscal.DgiiEnv
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.fiscal.TaxId
import com.vitrinapos.platform.rememberFileExchange
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.components.touchHorizontalScroll
import androidx.compose.runtime.saveable.rememberSaveable

internal const val URL_VIAFIRMA = "https://www.viafirma.do/certificado-procesos-tributarios/"
internal const val URL_DIGIFIRMA = "https://digi.camarasantodomingo.do/"
internal const val URL_NOVOFIRMA = "https://novofirma.com/"
internal const val URL_OFV = "https://dgii.gov.do/OFV/home.aspx"
private const val URL_DOCS = "https://dgii.gov.do/cicloContribuyente/facturacion/comprobantesFiscalesElectronicosE-CF/Paginas/documentacionSobreE-CF.aspx"

@Composable
private fun Page(title: String, subtitle: String? = null, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    val app = LocalAppState.current
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title, subtitle = subtitle, onBack = { app.back() }) { actions() }
        Column(
            Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)
                .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
private fun StepRow(done: Boolean, title: String, detail: String, badge: String? = null, badgeWarn: Boolean = false, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(if (done) AppTheme.extra.ok else AppTheme.extra.line),
                contentAlignment = Alignment.Center,
            ) { if (done) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            if (badge != null) Pill(badge, if (badgeWarn) AppTheme.extra.warn else MaterialTheme.colorScheme.primary,
                if (badgeWarn) AppTheme.extra.warnSoft else MaterialTheme.colorScheme.primaryContainer)
        }
    }
}

// ================= Panel =================

@Composable
fun FiscalScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val cert by app.repo.fiscal.certificate.collectAsState()
    val envName = DgiiEnv.of(s.fiscalEnv).name
    // Solo lo del ambiente actual: lo de pruebas no se mezcla con producción.
    val ranges = app.repo.fiscalRanges.collectAsState().value.filter { it.inEnv(envName) }
    val docs = app.repo.ecfDocs.collectAsState().value.filter { it.inEnv(envName) }
    var testing by remember { mutableStateOf(false) }
    var confirmEnable by remember { mutableStateOf(false) }
    var confirmProd by remember { mutableStateOf(false) }
    val steps = FiscalSteps.parse(s.fiscalSteps)
    val missing = app.repo.fiscal.missing(s)
    val emitterOk = missing.none { it.startsWith("RNC") || it.startsWith("Razón") || it.startsWith("Dirección") }
    val isClient = app.repo.role == NetRole.CLIENT
    val cloud = app.repo.fiscal.cloudMode
    val cloudCert = remember(s.fiscalCloudCert) { CloudCert.parse(s.fiscalCloudCert) }

    // Con comprobantes del ambiente actual sin enviar no se cambia de ambiente (el núcleo lo revisa y explica por qué).
    fun setEnv(e: DgiiEnv) = scope.launch {
        runCatching { app.repo.updateSettings { it.copy(fiscalEnv = e.name) } }
            .onSuccess { app.toast("Ambiente: ${e.title}") }
            .onFailure { app.toast(it.message ?: "No se pudo cambiar el ambiente") }
    }
    fun askProd() = scope.launch {
        val problem = withContext(app.platform.io) { app.repo.fiscal.envChangeProblem(DgiiEnv.PROD.name) }
        if (problem != null) app.toast(problem) else confirmProd = true
    }

    Page("Facturación electrónica", "DGII · e-CF") {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            DgiiEnv.entries.forEachIndexed { i, e ->
                SegmentedButton(selected = envName == e.name, onClick = { if (e.name != envName) { if (e == DgiiEnv.PROD) askProd() else setEnv(e) } },
                    shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(e.title, fontSize = 12.sp) }
            }
        }
        Text(
            when (DgiiEnv.of(s.fiscalEnv)) {
                DgiiEnv.TEST -> "Pruebas: para practicar. Las facturas no tienen validez fiscal."
                DgiiEnv.CERT -> "Certificación: para el set de pruebas que pide la DGII antes de autorizarte."
                DgiiEnv.PROD -> "Producción: facturas reales con validez fiscal."
            },
            fontSize = 12.sp, color = AppTheme.extra.muted,
        )
        FiscalAlertCards()
        if (cloud) CloudCard("La nube firma y envía a la DGII", "Aunque los equipos estén apagados. Sin internet, un equipo firma solo si el administrador lo permite.")
        StepRow(emitterOk, "Datos del negocio", if (s.fiscalRnc.isBlank()) "Persona física o empresa, RNC y dirección" else "${s.fiscalName.ifBlank { s.businessName }} · ${TaxId.format(TaxId.digits(s.fiscalRnc))}") {
            app.open(Screen.FiscalEmitter)
        }
        if (cloud) StepRow(cloudCert != null, "Certificado digital",
            cloudCert?.let { "En la nube · ${it.holder} · vence ${Time.date(it.notAfter)}" } ?: "Cómo conseguirlo y subirlo a la nube",
            badge = if (cloudCert == null) "Agregar" else null) { app.open(Screen.FiscalCert) }
        else StepRow(cert != null, "Certificado digital", cert?.let { "${it.holder} · vence ${Time.date(it.notAfter)}" } ?: "Cómo conseguirlo y agregarlo en este equipo",
            badge = if (cert == null) "Agregar" else null) { app.open(Screen.FiscalCert) }
        StepRow(FiscalSteps.AUTHORIZED in steps, "Certificarme con la DGII", "Asistente paso a paso: pruebas, formulario y producción",
            badge = if (FiscalSteps.AUTHORIZED in steps) null else "Asistente", badgeWarn = true) { app.open(Screen.FiscalDgii) }
        StepRow(ranges.isNotEmpty(), "Secuencias e-NCF", if (ranges.isEmpty()) "Los rangos de números que autoriza la DGII" else ranges.groupBy { it.type }.keys.joinToString(" · ") { "E$it" }) {
            app.open(Screen.FiscalSequences)
        }
        if (cloud) {
            val ready = cloudCert != null && TaxId.digits(s.fiscalRnc).length in listOf(9, 11)
            StepRow(ready, "Servicios para recibir facturas",
                if (ready) "Listos en la nube · 3 direcciones para la DGII" else "Faltan el RNC del negocio y el certificado en la nube",
                badge = if (ready) null else "Pendiente", badgeWarn = true) { app.open(Screen.FiscalServices) }
        }
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Probar conexión con la DGII", fontWeight = FontWeight.SemiBold)
                    Text(
                        if (cloud) "La nube pide un token en ${DgiiEnv.of(s.fiscalEnv).title.lowercase()} con el certificado"
                        else "Pide un token en ${DgiiEnv.of(s.fiscalEnv).title.lowercase()} con el certificado de este equipo",
                        fontSize = 12.sp, color = AppTheme.extra.muted,
                    )
                }
                OutlinedButton(enabled = (if (cloud) cloudCert != null else cert != null) && !testing, onClick = {
                    testing = true
                    scope.launch {
                        val msg = if (cloud) runCatching { app.graph.cloud?.testDgii()?.message ?: "Sin conexión con la nube" }.getOrElse { it.message ?: "No se pudo probar" }
                        else runCatching { withContext(app.platform.io) { app.repo.fiscal.testConnection() } }.getOrElse { "La DGII respondió: ${it.message}" }
                        testing = false
                        app.toast(msg)
                    }
                }) { if (testing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Probar") }
            }
        }
        AppCard(color = if (s.fiscalEnabled) AppTheme.extra.okSoft else MaterialTheme.colorScheme.surface) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Facturar con e-CF", fontWeight = FontWeight.Bold)
                    Text(
                        if (s.fiscalEnabled) "Cada venta sale con su comprobante electrónico firmado." else "Mientras esté apagado, las ventas salen como hoy, sin e-CF.",
                        fontSize = 12.sp, color = AppTheme.extra.muted,
                    )
                }
                Switch(s.fiscalEnabled, { on ->
                    if (!on) scope.launch { app.repo.updateSettings { it.copy(fiscalEnabled = false) } } else confirmEnable = true
                }, enabled = !isClient)
            }
        }
        SectionTitle("Comprobantes")
        if (cloud) {
            val received by app.repo.ecfReceived.collectAsState()
            val waiting = received.count { it.status == "PENDING" }
            val unverified = received.count { it.dgiiCheck == "PENDING" || it.dgiiCheck == "FAILED" }
            StepRow(received.isNotEmpty(), "Facturas recibidas", if (received.isEmpty()) "Las e-CF que te envían tus suplidores" else
                "${received.size} recibidas · $waiting por responder" + (if (unverified > 0) " · $unverified por verificar" else ""),
                badge = if (waiting > 0) "$waiting por responder" else null, badgeWarn = true) { app.open(Screen.FiscalReceived) }
        }
        if (app.allows(Screen.DgiiReports)) StepRow(true, "Reportes para la DGII", "606, ayuda para el IT-1 y el IR-17, y las fechas del mes") { app.open(Screen.DgiiReports) }
        StepRow(docs.isNotEmpty(), "Comprobantes emitidos", "${docs.count { it.status == EcfStatus.ACCEPTED }} aceptados · ${docs.count { it.status == EcfStatus.SIGNED || it.status == EcfStatus.SENT }} pendientes") {
            app.open(Screen.FiscalDocs)
        }
        TextButton(onClick = { app.platform.openUrl(URL_DOCS) }) {
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Documentación oficial de la DGII")
        }
    }
    if (confirmEnable) {
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { confirmEnable = false },
            title = { Text(if (missing.isEmpty() && ranges.isNotEmpty()) "Activar facturación electrónica" else "Falta completar") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (missing.isEmpty() && ranges.isNotEmpty()) {
                        Text("Desde ahora cada venta se firma como e-CF en ambiente ${DgiiEnv.of(s.fiscalEnv).title.lowercase()} y se envía a la DGII.")
                        Text("Con la facturación activa no se pueden restaurar respaldos ni cargar datos de ejemplo, para no repetir números.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    } else {
                        (missing + if (ranges.isEmpty()) listOf("Al menos un rango de secuencias e-NCF") else emptyList()).forEach { Text("• $it") }
                    }
                }
            },
            confirmButton = {
                if (missing.isEmpty() && ranges.isNotEmpty()) TextButton(onClick = {
                    confirmEnable = false
                    scope.launch { app.repo.updateSettings { it.copy(fiscalEnabled = true) }; app.toast("Facturación electrónica activa") }
                }) { Text("Activar") } else TextButton(onClick = { confirmEnable = false }) { Text("Entendido") }
            },
            dismissButton = { if (missing.isEmpty() && ranges.isNotEmpty()) TextButton(onClick = { confirmEnable = false }) { Text("Cancelar") } },
        )
    }
    if (confirmProd) {
        com.vitrinapos.ui.components.ConfirmDialog(
            "Pasar a producción", "Úsalo solo cuando la DGII ya te autorizó como emisor electrónico. Desde ahí las facturas tienen validez fiscal. " +
                "Lo de pruebas queda aparte: no se envía a la DGII real y sus números no cuentan. Registra las secuencias reales en Secuencias e-NCF.",
            "Pasar a producción", onConfirm = { setEnv(DgiiEnv.PROD) }, onDismiss = { confirmProd = false },
        )
    }
}

// ================= Datos del negocio =================

@Composable
fun FiscalEmitterScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    var kind by remember { mutableStateOf(s.fiscalKind) }
    var rnc by remember { mutableStateOf(s.fiscalRnc.ifBlank { s.taxId }) }
    var name by remember { mutableStateOf(s.fiscalName.ifBlank { s.businessName }) }
    var trade by remember { mutableStateOf(s.fiscalTradeName.ifBlank { s.businessName }) }
    var address by remember { mutableStateOf(s.fiscalAddress.ifBlank { s.address }) }
    var phone by remember { mutableStateOf(s.fiscalPhone.ifBlank { s.phone }) }
    var email by remember { mutableStateOf(s.fiscalEmail) }
    val check = TaxId.check(rnc)
    val idOk = if (kind == "FISICA") check.valid || check.digits.length == 11 else check.valid && check.kind == TaxId.Kind.RNC
    val ok = idOk && name.isNotBlank() && address.isNotBlank() && (email.isBlank() || Ecf.emailOk(email))

    Page("Datos del negocio", "Como aparecen en la DGII", actions = {
        TextButton(enabled = ok, onClick = {
            scope.launch {
                app.repo.updateSettings {
                    it.copy(fiscalKind = kind, fiscalRnc = check.digits, fiscalName = name.trim(), fiscalTradeName = trade.trim(),
                        fiscalAddress = address.trim(), fiscalPhone = phone.trim(), fiscalEmail = email.trim())
                }
                app.toast("Datos guardados"); app.back()
            }
        }) { Text("Guardar", fontWeight = FontWeight.Bold) }
    }) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = kind == "FISICA", onClick = { kind = "FISICA" }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Persona física") }
            SegmentedButton(selected = kind == "JURIDICA", onClick = { kind = "JURIDICA" }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Empresa (SRL, SA…)") }
        }
        Text(
            if (kind == "FISICA") "Facturas a tu nombre con tu cédula o tu RNC. El certificado digital es tuyo."
            else "Facturas a nombre de la empresa con su RNC. El certificado lo compra el representante legal o la persona que firmará.",
            fontSize = 12.sp, color = AppTheme.extra.muted,
        )
        TextInput(rnc, { rnc = it }, if (kind == "FISICA") "Cédula o RNC *" else "RNC de la empresa *", keyboard = KeyboardType.Number,
            error = if (rnc.isNotBlank() && !idOk) (if (kind == "JURIDICA" && check.kind == TaxId.Kind.CEDULA) "Una empresa usa su RNC de 9 números" else check.message) else null)
        if (idOk) Text("✓ ${TaxId.format(check.digits)}", fontSize = 12.sp, color = AppTheme.extra.ok)
        TextInput(name, { name = it }, if (kind == "FISICA") "Nombre completo, como en la DGII *" else "Razón social *")
        TextInput(trade, { trade = it }, "Nombre comercial")
        TextInput(address, { address = it.take(100) }, "Dirección *")
        TextInput(phone, { phone = it }, "Teléfono", keyboard = KeyboardType.Phone)
        TextInput(email, { email = it }, "Correo", keyboard = KeyboardType.Email, error = if (email.isNotBlank() && !Ecf.emailOk(email)) "Revisa el correo" else null)
    }
}

// ================= Certificado =================

@Composable
fun FiscalCertScreen() {
    if (LocalAppState.current.repo.fiscal.cloudMode) { FiscalCloudCertScreen(); return }
    FiscalLocalCertScreen()
}

@Composable
private fun CloudCard(title: String, detail: String) {
    AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.CloudDone, null, tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Bold)
                Text(detail, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
    }
}

@Composable
private fun CertProviders(juridica: Boolean) {
    AppCard(color = AppTheme.extra.warnSoft) {
        Text(
            if (juridica) "Lo compra el representante legal (o la persona que firmará por la empresa) con su cédula. Es un certificado de persona física para procedimientos tributarios."
            else "Lo compras tú, con tu cédula. Es un certificado de persona física para procedimientos tributarios. Dura 1 año.",
            fontSize = 13.sp,
        )
    }
    ProviderCard("Avansi · Viafirma", "RD$2,360 por año (precio publicado)", URL_VIAFIRMA)
    ProviderCard("Digifirma · Cámara de Comercio de Santo Domingo", "US$29.95 por 1 año · US$45 por 2 años (precio publicado)", URL_DIGIFIRMA)
    ProviderCard("Novofirma", "Precio en su página", URL_NOVOFIRMA)
    Text("La compra y la verificación de identidad se hacen en la página de la entidad. Al final descargas un archivo .p12 y eliges su contraseña. El certificado gratuito de la DGII solo sirve en su facturador.",
        fontSize = 12.sp, color = AppTheme.extra.muted)
}

/** Certificado en la nube (2.4): se sube una vez para todo el negocio; los equipos guardan copia solo si el administrador lo permite. */
@Composable
private fun FiscalCloudCertScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val cc = remember(s.fiscalCloudCert) { CloudCert.parse(s.fiscalCloudCert) }
    val copies = remember(s.fiscalCertCopies) { CertCopy.parse(s.fiscalCertCopies) }
    val files = rememberFileExchange()
    var fileBytes by remember { mutableStateOf<ByteArray?>(null) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }

    fun toggleCopies() = scope.launch {
        runCatching {
            // Al apagarlo se vacía la lista: cada equipo borra su copia.
            app.repo.updateSettings { it.copy(fiscalCertOnClients = !it.fiscalCertOnClients, fiscalCertCopies = if (it.fiscalCertOnClients) "" else it.fiscalCertCopies) }
        }.onFailure { app.toast(it.message ?: "No se pudo cambiar") }
    }

    Page("Certificado digital", "Para firmar las facturas") {
        if (cc != null) {
            AppCard(color = AppTheme.extra.okSoft) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.ok), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Check, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cc.holder, fontWeight = FontWeight.Bold)
                        Text("Identificación ${TaxId.format(cc.holderId)} (campo SN)", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Pill("En la nube", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                }
            }
            AppCard {
                KeyValue("Emitido por", cc.issuer)
                KeyValue("Válido desde", Time.date(cc.notBefore))
                val days = ((cc.notAfter - Time.now()) / 86_400_000L).toInt()
                KeyValue("Vence", Time.date(cc.notAfter), valueColor = if (days < 30) AppTheme.extra.danger else Color.Unspecified)
                KeyValue("Subido por", "${cc.by} · ${Time.date(cc.at)}")
                if (days < 30) Text(if (days < 0) "Venció: renuévalo con la entidad para seguir facturando." else "Vence en $days días: renuévalo a tiempo.", fontSize = 12.sp, color = AppTheme.extra.danger)
                if (cc.holderId.length == 9) Text("Ojo: la DGII pide un certificado de persona física. Este parece de empresa.", fontSize = 12.sp, color = AppTheme.extra.warn)
            }
            SectionTitle("Sin internet")
            AppCard(onClick = { toggleCopies() }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Firmar sin internet en los equipos", fontWeight = FontWeight.SemiBold)
                        Text("Cada equipo guarda una copia cifrada para facturar si se cae la red. La nube envía esas facturas al volver.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Switch(s.fiscalCertOnClients, { toggleCopies() })
                }
            }
            if (s.fiscalCertOnClients) AppCard {
                Text("Equipos con copia", fontSize = 12.sp, color = AppTheme.extra.muted)
                if (copies.isEmpty()) Text("Todavía ninguno: cada equipo conectado la recibe en un minuto.", fontSize = 13.sp)
                copies.forEach { c ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Devices, null, tint = AppTheme.extra.muted, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(c.name, modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Pill(if (c.deviceId == app.repo.deviceId) "Este equipo" else "Copia guardada", AppTheme.extra.ok, AppTheme.extra.okSoft)
                    }
                }
            }
            Text("Si lo apagas, las copias se borran de los equipos y sin internet no se podrá vender con comprobante fiscal.", fontSize = 12.sp, color = AppTheme.extra.muted)
            TextButton(onClick = { confirmRemove = true }) { Text("Quitar el certificado de la nube", color = MaterialTheme.colorScheme.error) }
            SectionTitle("Reemplazar o renovar")
        } else {
            SectionTitle("1. Conseguir el certificado")
            CertProviders(s.fiscalKind == "JURIDICA")
            SectionTitle("2. Subirlo a la nube")
        }
        Surface(
            onClick = { files.open(arrayOf("application/x-pkcs12", "application/octet-stream", "*/*"), read = { fileBytes = it.readBytes() }, onDone = { ok -> if (!ok) app.toast("No se abrió el archivo") }) },
            shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.UploadFile, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                Text(if (fileBytes == null) "Elegir el archivo .p12 o .pfx" else "Archivo listo (${(fileBytes!!.size + 1023) / 1024} KB)", fontWeight = FontWeight.SemiBold)
            }
        }
        TextInput(password, { password = it; error = null }, "Contraseña del certificado", visual = PasswordVisualTransformation(), error = error)
        Button(
            enabled = fileBytes != null && password.isNotEmpty() && !busy,
            onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching {
                        val c = app.graph.cloud ?: throw IllegalStateException("Sin conexión con la nube")
                        c.uploadCertificate(fileBytes!!, password).also { runCatching { c.pull() } }
                    }
                        .onSuccess { fileBytes = null; password = ""; error = null; app.toast(it.message.ifBlank { "Certificado guardado en la nube" }) }
                        .onFailure { error = it.message }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
        ) { if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White) else Text("Verificar y subir a la nube", fontWeight = FontWeight.Bold) }
        Text("Se sube una sola vez para todo el negocio. La nube hace una firma de prueba y lo guarda cifrado; la contraseña no se guarda en texto. Solo quien maneja la facturación puede subirlo o quitarlo.",
            fontSize = 12.sp, color = AppTheme.extra.muted)
    }
    if (confirmRemove) com.vitrinapos.ui.components.ConfirmDialog(
        "Quitar el certificado de la nube", "La nube y los equipos no podrán firmar facturas hasta que lo subas otra vez.", "Quitar",
        onConfirm = {
            scope.launch {
                runCatching { app.graph.cloud?.let { it.removeCertificate(); runCatching { it.pull() } } ?: throw IllegalStateException("Sin conexión con la nube") }
                    .onSuccess { app.toast("Certificado quitado de la nube") }.onFailure { app.toast(it.message ?: "No se pudo quitar") }
            }
        },
        onDismiss = { confirmRemove = false }, destructive = true,
    )
}

/** Certificado guardado en este equipo (equipo solo o en red local). */
@Composable
private fun FiscalLocalCertScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val cert by app.repo.fiscal.certificate.collectAsState()
    val files = rememberFileExchange()
    var fileBytes by remember { mutableStateOf<ByteArray?>(null) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    val isClient = app.repo.role == NetRole.CLIENT
    val juridica = s.fiscalKind == "JURIDICA"

    Page("Certificado digital", "Para firmar las facturas") {
        val c = cert
        if (c != null) {
            AppCard(color = AppTheme.extra.okSoft) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.ok), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Check, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.holder, fontWeight = FontWeight.Bold)
                        Text("Identificación ${TaxId.format(c.holderId)} (campo SN)", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                }
            }
            AppCard {
                KeyValue("Emitido por", c.issuer)
                KeyValue("Válido desde", Time.date(c.notBefore))
                val days = ((c.notAfter - Time.now()) / 86_400_000L).toInt()
                KeyValue("Vence", Time.date(c.notAfter), valueColor = if (days < 30) AppTheme.extra.danger else Color.Unspecified)
                if (days < 30) Text(if (days < 0) "Venció: renuévalo con la entidad para seguir facturando." else "Vence en $days días: renuévalo a tiempo.", fontSize = 12.sp, color = AppTheme.extra.danger)
                if (!c.looksLikePerson) Text("Ojo: la DGII pide un certificado de persona física. Este parece de empresa.", fontSize = 12.sp, color = AppTheme.extra.warn)
            }
            Text("Guardado cifrado en este equipo. Lo puedes reemplazar cuando lo renueves.", fontSize = 12.sp, color = AppTheme.extra.muted)
            if (!isClient && app.repo.role == NetRole.SERVER) {
                AppCard(onClick = { scope.launch { app.repo.updateSettings { it.copy(fiscalCertOnClients = !s.fiscalCertOnClients) } } }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Permitir firmar en las cajas", fontWeight = FontWeight.SemiBold)
                            Text("Las cajas reciben una copia cifrada para facturar aunque se caiga la red", fontSize = 12.sp, color = AppTheme.extra.muted)
                        }
                        Switch(s.fiscalCertOnClients, { on -> scope.launch { app.repo.updateSettings { it.copy(fiscalCertOnClients = on) } } })
                    }
                }
            }
            TextButton(onClick = { confirmRemove = true }) { Text("Quitar el certificado de este equipo", color = MaterialTheme.colorScheme.error) }
            SectionTitle("Reemplazar o renovar")
        } else {
            SectionTitle("1. Conseguir el certificado")
            AppCard(color = AppTheme.extra.warnSoft) {
                Text(
                    if (juridica) "Lo compra el representante legal (o la persona que firmará por la empresa) con su cédula. Es un certificado de persona física para procedimientos tributarios."
                    else "Lo compras tú, con tu cédula. Es un certificado de persona física para procedimientos tributarios. Dura 1 año.",
                    fontSize = 13.sp,
                )
            }
            ProviderCard("Avansi · Viafirma", "RD$2,360 por año (precio publicado)", URL_VIAFIRMA)
            ProviderCard("Digifirma · Cámara de Comercio de Santo Domingo", "US$29.95 por 1 año · US$45 por 2 años (precio publicado)", URL_DIGIFIRMA)
    ProviderCard("Novofirma", "Precio en su página", URL_NOVOFIRMA)
            Text("La compra y la verificación de identidad se hacen en la página de la entidad. Al final descargas un archivo .p12 y eliges su contraseña. El certificado gratuito de la DGII solo sirve en su facturador.",
                fontSize = 12.sp, color = AppTheme.extra.muted)
            SectionTitle("2. Agregarlo aquí")
        }
        if (isClient) {
            OutlinedButton(onClick = {
                if (busy) return@OutlinedButton
                busy = true
                scope.launch {
                    runCatching { app.graph.client!!.fetchFiscalCertificate() }
                        .onSuccess { app.toast("Certificado recibido del equipo principal") }
                        .onFailure { app.toast(it.message ?: "No se pudo traer el certificado") }
                    busy = false
                }
            }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), enabled = !busy) { Text("Traer el certificado del equipo principal") }
            Text("O agrega el archivo .p12 directamente en esta caja:", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        Surface(
            onClick = { files.open(arrayOf("application/x-pkcs12", "application/octet-stream", "*/*"), read = { fileBytes = it.readBytes() }, onDone = { ok -> if (!ok) app.toast("No se abrió el archivo") }) },
            shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.UploadFile, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                Text(if (fileBytes == null) "Elegir el archivo .p12 o .pfx" else "Archivo listo (${(fileBytes!!.size + 1023) / 1024} KB)", fontWeight = FontWeight.SemiBold)
            }
        }
        TextInput(password, { password = it; error = null }, "Contraseña del certificado", visual = PasswordVisualTransformation(), error = error)
        Button(
            enabled = fileBytes != null && password.isNotEmpty() && !busy,
            onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching { withContext(app.platform.io) { app.repo.fiscal.installCertificate(fileBytes!!, password.toCharArray()) } }
                        .onSuccess { fileBytes = null; password = ""; error = null; app.toast("Certificado verificado y guardado") }
                        .onFailure { error = it.message }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp),
        ) { if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White) else Text("Verificar y guardar", fontWeight = FontWeight.Bold) }
        Text("Al guardar, la app lee el certificado, hace una firma de prueba y lo guarda cifrado. La contraseña no se guarda en texto.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
    if (confirmRemove) com.vitrinapos.ui.components.ConfirmDialog(
        "Quitar el certificado", "Este equipo no podrá firmar facturas hasta que lo agregues otra vez.", "Quitar",
        onConfirm = { app.repo.fiscal.removeCertificate(); app.toast("Certificado quitado") }, onDismiss = { confirmRemove = false }, destructive = true,
    )
}

@Composable
private fun ProviderCard(name: String, price: String, url: String) {
    val app = LocalAppState.current
    AppCard(onClick = { if (!app.platform.openUrl(url)) app.toast("Abre $url en el navegador") }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold)
                Text(price, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Abrir", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

// ================= Secuencias =================

@Composable
fun FiscalSequencesScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    // Secuencias y números del ambiente actual (las de pruebas no cuentan en producción).
    val envName = DgiiEnv.of(app.settings.fiscalEnv).name
    val ranges = app.repo.fiscalRanges.collectAsState().value.filter { it.inEnv(envName) }
    val blocks = app.repo.fiscalBlocks.collectAsState().value.filter { it.inEnv(envName) }
    val docs = app.repo.ecfDocs.collectAsState().value.filter { it.inEnv(envName) }
    var type by remember { mutableStateOf(EcfType.CONSUMO) }
    var from by remember { mutableStateOf("") }
    var to by remember { mutableStateOf("") }
    var expires by remember { mutableStateOf("") }
    val fmt = DateTimeFormatter.ofPattern("d/M/yyyy")
    val expDate = runCatching { LocalDate.parse(expires.trim(), fmt) }.getOrNull()
    val fromN = from.filter(Char::isDigit).toLongOrNull()
    val toN = to.filter(Char::isDigit).toLongOrNull()
    val valid = fromN != null && toN != null && fromN in 1..toN && (expires.isBlank() || expDate != null)

    Page("Secuencias e-NCF", "Números autorizados por la DGII · ${DgiiEnv.of(envName).title}") {
        if (ranges.isEmpty()) Text("Todavía no hay rangos. En la Oficina Virtual pide la autorización de secuencias y escribe aquí lo que te asignen.", fontSize = 13.sp, color = AppTheme.extra.muted)
        ranges.forEach { r ->
            val t = EcfType.of(r.type.toInt())
            val used = docs.count { it.type == r.type && it.encf.takeLast(10).toLongOrNull()?.let { n -> n in r.fromNo..r.toNo } == true }
            val total = r.toNo - r.fromNo + 1
            val reserved = blocks.filter { it.parentId == r.id }
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${t.prefix} · ${t.short}", fontWeight = FontWeight.Bold)
                        Text("${Ecf.encf(t, r.fromNo)} a ${Ecf.encf(t, r.toNo)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                        val gone = (r.expiresAt ?: Long.MAX_VALUE) < Time.now()
                        Text("Usados $used de $total" + (r.expiresAt?.let { if (gone) " · venció ${Time.date(it)}" else " · vence ${Time.date(it)}" } ?: ""), fontSize = 12.sp,
                            color = if (gone) AppTheme.extra.danger else if (total - used < 50) AppTheme.extra.warn else AppTheme.extra.muted)
                        if (reserved.isNotEmpty()) Text(if (reserved.size == 1) "1 bloque entregado a un equipo" else "${reserved.size} bloques entregados a equipos", fontSize = 11.sp, color = AppTheme.extra.muted)
                    }
                    if (reserved.isEmpty()) IconButton(onClick = { scope.launch { runCatching { app.repo.deleteFiscalRange(r.id) }.onFailure { app.toast(it.message ?: "No se pudo borrar") } } }) {
                        Icon(Icons.Rounded.Delete, "Borrar", tint = AppTheme.extra.danger)
                    }
                }
            }
        }
        EcfVoidsSection()
        SectionTitle("Registrar un rango autorizado")
        Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(EcfType.CONSUMO, EcfType.CREDITO_FISCAL, EcfType.NOTA_CREDITO, EcfType.NOTA_DEBITO, EcfType.COMPRAS, EcfType.GASTOS_MENORES, EcfType.GUBERNAMENTAL).forEach { t ->
                com.vitrinapos.ui.components.FlatFilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.prefix, fontSize = 12.sp) }, shape = RoundedCornerShape(10.dp))
            }
        }
        Text(type.title, fontSize = 12.sp, color = AppTheme.extra.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TextInput(from, { from = it }, "Desde (número)", Modifier.weight(1f), keyboard = KeyboardType.Number)
            TextInput(to, { to = it }, "Hasta (número)", Modifier.weight(1f), keyboard = KeyboardType.Number)
        }
        com.vitrinapos.ui.components.DatePickerField(expires, { expires = it }, "Vence (día/mes/año)", future = true, error = if (expires.isNotBlank() && expDate == null) "Escribe la fecha como 31/12/2027" else null, tag = "rango-vence")
        if (fromN != null && toN != null && valid) Text("${Ecf.encf(type, fromN)} a ${Ecf.encf(type, toN)} · ${toN - fromN + 1} números", fontSize = 12.sp, color = AppTheme.extra.ok)
        Button(enabled = valid, onClick = {
            scope.launch {
                val exp = expDate?.atTime(23, 59, 59)?.atZone(Ecf.zone)?.toInstant()?.toEpochMilli()
                runCatching { app.repo.saveFiscalRange(type.code, fromN!!, toN!!, exp) }
                    .onSuccess { from = ""; to = ""; expires = ""; app.toast("Rango registrado") }
                    .onFailure { app.toast(it.message ?: "No se pudo registrar") }
            }
        }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(12.dp)) { Text("Registrar rango") }
        Text("Cada equipo toma bloques de ${app.settings.fiscalBlockSize} números de estos rangos, así una caja puede facturar aunque se caiga la red. Los números que un equipo no llegue a usar (al salir del negocio o al vencer la secuencia) se anulan solos ante la DGII.",
            fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

// ================= Comprobantes =================

@Composable
fun FiscalDocsScreen() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    // Comprobantes del ambiente actual: al pasar a producción, los de pruebas quedan aparte.
    val envName = DgiiEnv.of(app.settings.fiscalEnv).name
    val docs = app.repo.ecfDocs.collectAsState().value.filter { it.inEnv(envName) }
    val note by app.repo.fiscal.sendingNote.collectAsState()
    var sending by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(0) }
    val sym = app.settings.currencySymbol
    val pending = docs.filter { it.status == EcfStatus.SIGNED || it.status == EcfStatus.SENT }
    val bad = docs.filter { (it.status == EcfStatus.REJECTED || it.status == EcfStatus.ERROR || it.status == EcfStatus.REVIEW) && it.replacedBy.isBlank() }
    var reissue by remember { mutableStateOf<com.vitrinapos.db.EcfDoc?>(null) }
    reissue?.let { d -> ReissueEcfDialog(d) { reissue = null } }
    val canReissueHere = app.can(com.vitrinapos.data.Permission.FISCAL) && app.can(com.vitrinapos.data.Permission.VOID_SALES)
    val oldest = docs.filter { it.status == EcfStatus.SIGNED }.minOfOrNull { it.signedAt }
    var kind by rememberSaveable { mutableStateOf(0) }
    val kinds = listOf<Pair<String, (Long) -> Boolean>>(
        "Todos" to { _ -> true }, "Ventas" to { t -> t == 31L || t == 32L || t == 45L }, "Compras (E41)" to { t -> t == 41L },
        "Gastos menores (E43)" to { t -> t == 43L }, "Notas" to { t -> t == 33L || t == 34L },
    )
    val list = when (filter) { 1 -> pending; 2 -> bad; else -> docs }.filter { kinds[kind].second(it.type) }
    val cloud = app.repo.fiscal.cloudMode
    val canSend = app.repo.role != NetRole.CLIENT && !cloud

    Page("Comprobantes e-CF", if (cloud) "Los envía la nube a la DGII · ${DgiiEnv.of(app.settings.fiscalEnv).title}" else "${DgiiEnv.of(app.settings.fiscalEnv).title} · últimos ${docs.size}", actions = {
        if (canSend) TextButton(enabled = !sending, onClick = {
            sending = true
            scope.launch {
                val n = runCatching { withContext(app.platform.io) { app.repo.fiscal.sendPending() } }.getOrElse { app.toast(it.message ?: "Error"); 0 }
                sending = false
                app.toast(if (n > 0) "$n actualizados" else note.ifBlank { "Nada nuevo" })
            }
        }) { Text(if (sending) "Enviando…" else "Enviar ahora") }
    }) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                Triple("Aceptados", docs.count { it.status == EcfStatus.ACCEPTED || it.status == EcfStatus.CONDITIONAL }, AppTheme.extra.ok),
                Triple("Pendientes", pending.size, AppTheme.extra.warn),
                Triple("Por revisar", bad.size, AppTheme.extra.danger),
            ).forEachIndexed { i, (label, n, color) ->
                AppCard(Modifier.weight(1f), onClick = { filter = if (i == 0) 0 else i }, padding = PaddingValues(10.dp)) {
                    Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
                    Text(n.toString(), fontWeight = FontWeight.Bold, fontSize = 22.sp, color = color)
                }
            }
        }
        if (oldest != null) {
            val left = ((oldest + Fiscal.CONTINGENCY_MS - Time.now()) / 3_600_000L).toInt()
            AppCard(color = if (left < 12) AppTheme.extra.dangerSoft else AppTheme.extra.warnSoft) {
                Text(
                    "${docs.count { it.status == EcfStatus.SIGNED }} firmados esperan envío. " +
                        if (left > 0) "Plazo para enviarlos: $left h." else "Pasó el plazo de 72 h: envíalos cuanto antes.",
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
                if (note.isNotBlank()) Text(note, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
        }
        // e-NCF firmados sin conexión que no se usaron: la venta ya estaba con otro comprobante (2.7b).
        val voidedDone by androidx.compose.runtime.produceState(emptySet<String>(), docs.size) {
            value = app.repo.recentEcfVoids(200).filter { it.status == EcfVoidStatus.DONE && it.fromNo == it.toNo }.map { Ecf.encf(EcfType.of(it.type.toInt()), it.fromNo) }.toSet()
        }
        val meta by app.repo.meta.collectAsState()
        val unused = remember(meta) { app.repo.unusedEcfs.filter { it.first !in voidedDone } }
        if (unused.isNotEmpty()) AppCard(color = AppTheme.extra.warnSoft) {
            Text("${unused.size} ${if (unused.size == 1) "número e-NCF quedó" else "números e-NCF quedaron"} sin uso", fontWeight = FontWeight.Bold, color = AppTheme.extra.warn)
            Text(
                "Se firmaron sin conexión, pero la venta ya estaba registrada con otro comprobante. No tienen validez: " +
                    "si el cliente se llevó un ticket con alguno, dale el ticket nuevo de la venta. Se anulan solos ante la DGII.",
                fontSize = 13.sp,
            )
            Text(unused.joinToString(" · ") { "${it.first} (${Time.date(it.second)})" }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (docs.any { it.type == 41L || it.type == 43L || it.type == 33L }) Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEachIndexed { i, (label, _) -> com.vitrinapos.ui.components.FlatFilterChip(selected = kind == i, onClick = { kind = i }, label = { Text(label) }) }
        }
        if (docs.isEmpty()) Text("Todavía no hay comprobantes. Aparecen aquí al cobrar con la facturación electrónica activa.", color = AppTheme.extra.muted)
        list.forEach { d ->
            AppCard(onClick = d.saleId?.takeIf { it > 0 }?.let { sid -> { app.open(Screen.SaleDetail(sid)) } }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.encf, fontWeight = FontWeight.Bold)
                        Text("${Money.format(d.total, sym)} · ${EcfType.of(d.type.toInt()).short}" + (d.buyerName.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") +
                            (if (d.type == 41L && d.buyerRnc.isNotBlank()) " · ${TaxId.format(d.buyerRnc)}" else ""),
                            fontSize = 12.sp, color = AppTheme.extra.muted)
                        if (d.type == 41L) {
                            fun cents(tag: String) = Regex("<$tag>([0-9.]+)</$tag>").find(d.xml)?.groupValues?.get(1)?.toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: 0L
                            val ret = cents("TotalITBISRetenido") + cents("TotalISRRetencion")
                            if (ret > 0) Text("Retenido ${Money.format(ret, sym)}", fontSize = 12.sp, color = AppTheme.extra.warn)
                        }
                        EcfDeliveryLine(d)
                        if (d.buyerApproval.isNotBlank()) Text(
                            if (d.buyerApproval == "APPROVED") "El cliente la aprobó · ${d.buyerApprovalAt?.let { Time.date(it) } ?: ""}"
                            else "El cliente la rechazó" + (d.buyerApprovalNote.takeIf { it.isNotBlank() }?.let { ": “$it”" } ?: ""),
                            fontSize = 12.sp, color = if (d.buyerApproval == "APPROVED") AppTheme.extra.ok else AppTheme.extra.danger,
                        )
                        if (d.replacedBy.isNotBlank()) Text("Reemplazado por ${d.replacedBy}", fontSize = 12.sp, color = AppTheme.extra.ok, fontWeight = FontWeight.SemiBold)
                        if (d.message.isNotBlank() && d.status != EcfStatus.ACCEPTED && d.replacedBy.isBlank()) Text(d.message, fontSize = 12.sp, color = if (d.status == EcfStatus.REJECTED || d.status == EcfStatus.ERROR) AppTheme.extra.danger else if (d.status == EcfStatus.REVIEW) AppTheme.extra.warn else AppTheme.extra.muted, maxLines = 3)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        EcfStatusPill(d.status)
                        if (canReissue(d) && canReissueHere) TextButton(onClick = { reissue = d }) { Text("Volver a emitir", fontSize = 12.sp) }
                        if ((d.status == EcfStatus.ERROR || d.status == EcfStatus.REVIEW) && d.replacedBy.isBlank() && canSend) TextButton(onClick = { app.repo.fiscal.retry(d.id) }) { Text("Reintentar", fontSize = 12.sp) }
                        if (cloud && d.id > 0 && d.deliveryState in setOf("ERROR", "NOT_RECEIVED")) TextButton(onClick = {
                            scope.launch { runCatching { app.graph.cloud!!.retryDelivery(d.id) }.onSuccess { app.toast("La nube la vuelve a entregar") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                        }) { Text("Reintentar", fontSize = 12.sp) }
                        if ((d.status == EcfStatus.ERROR || d.status == EcfStatus.REVIEW) && d.replacedBy.isBlank() && cloud && d.id > 0) TextButton(onClick = {
                            scope.launch { runCatching { app.graph.cloud!!.retryEcf(d.id) }.onSuccess { app.toast("La nube lo vuelve a enviar") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                        }) { Text("Reintentar", fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}



// ================= Receptor electrónico (2.4b) =================

/** Dirección del negocio para los servicios que pide la DGII. */
private fun receptorBase(cloudUrl: String, rnc: String) = cloudUrl.trimEnd('/') + "/dgii/" + TaxId.digits(rnc)

@Composable
private fun CopyLine(label: String, value: String) {
    val app = LocalAppState.current
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(value, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { clip.setText(androidx.compose.ui.text.AnnotatedString(value)); app.toastCopied("Copiado") }) {
                Icon(Icons.Rounded.ContentCopy, "Copiar $label", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun FiscalServicesScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val rnc = TaxId.digits(s.fiscalRnc)
    val cc = remember(s.fiscalCloudCert) { CloudCert.parse(s.fiscalCloudCert) }
    val received by app.repo.ecfReceived.collectAsState()
    Page("Servicios para la DGII", "Recibir facturas de tus suplidores") {
        if (!app.repo.fiscal.cloudMode) {
            AppCard(color = AppTheme.extra.warnSoft) {
                Text("Necesitan la nube", fontWeight = FontWeight.Bold)
                Text("Estos servicios tienen que estar en internet las 24 horas. Funcionan cuando el negocio trabaja con la nube (Trabajo en red → En la nube).", fontSize = 13.sp)
            }
            return@Page
        }
        if (rnc.length != 9 && rnc.length != 11 || cc == null) {
            AppCard(color = AppTheme.extra.warnSoft) {
                Text("Falta completar", fontWeight = FontWeight.Bold)
                if (rnc.length != 9 && rnc.length != 11) Text("• El RNC del negocio (Datos del negocio)", fontSize = 13.sp)
                if (cc == null) Text("• El certificado digital en la nube: con él se firman los acuses de recibo", fontSize = 13.sp)
            }
            if (rnc.length != 9 && rnc.length != 11) return@Page
        }
        val last = received.maxOfOrNull { it.receivedAt }
        CloudCard("Activos en la nube", "Funcionan aunque los equipos estén apagados" + (last?.let { " · última factura recibida ${Time.dateTime(it)}" } ?: ""))
        val base = receptorBase(app.graph.cloudUrl, rnc)
        AppCard {
            Text("Dirección para la DGII", fontWeight = FontWeight.Bold)
            Text("Cópiala en la Oficina Virtual (solicitud de emisor electrónico). Es la misma para los tres servicios.", fontSize = 12.sp, color = AppTheme.extra.muted)
            CopyLine("Dirección de tu negocio", base)
        }
        AppCard {
            Text("Los tres servicios", fontWeight = FontWeight.Bold)
            CopyLine("Autenticación", "$base/fe/autenticacion/api/semilla")
            CopyLine("Recepción de e-CF", "$base/fe/recepcion/api/ecf")
            CopyLine("Aprobación comercial", "$base/fe/aprobacioncomercial/api/ecf")
        }
        AppCard(color = AppTheme.extra.warnSoft) {
            Text("Qué hace cada uno", fontWeight = FontWeight.Bold)
            Text("• Recepción: un suplidor te envía su factura electrónica; la nube la revisa y le responde el acuse de recibo firmado.", fontSize = 13.sp)
            Text("• Aprobación comercial: tus clientes te dicen si aceptan o rechazan las facturas que les emites.", fontSize = 13.sp)
            Text("• Autenticación: el suplidor se identifica con su certificado antes de enviar.", fontSize = 13.sp)
        }
        Text("Necesitan el certificado digital en la nube: con él se firman los acuses de recibo.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
}

private fun receivedPill(status: String): Triple<String, Boolean?, Unit> = Triple(
    when (status) { "APPROVED" -> "Aprobada"; "REJECTED" -> "Rechazada"; else -> "Por responder" },
    when (status) { "APPROVED" -> true; "REJECTED" -> false; else -> null }, Unit,
)

@Composable
private fun ReceivedPill(status: String) {
    val ex = AppTheme.extra
    val (label, ok, _) = receivedPill(status)
    when (ok) {
        true -> Pill(label, ex.ok, ex.okSoft)
        false -> Pill(label, ex.danger, ex.dangerSoft)
        null -> Pill(label, ex.warn, ex.warnSoft)
    }
}

/** Confirmación con la DGII de una factura recibida: texto y si es un problema (null = está bien, no se muestra nada). */
private fun receivedCheck(state: String): Pair<String, Boolean>? = when (state) {
    "PENDING" -> "Por verificar con la DGII" to false
    "FAILED" -> "La DGII no la confirma" to true
    else -> null
}

/** Facturas recibidas, con la columna "Inventario" (Entrar mercancía desde la factura, 61). */
@Composable
fun FiscalReceivedScreen() = ReceivedInvoicesScreen()

@Composable
fun FiscalReceivedDetailScreen(id: Long) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val sym = app.settings.currencySymbol
    val received by app.repo.ecfReceived.collectAsState()
    val r = received.firstOrNull { it.id == id }
    var rejecting by remember { mutableStateOf(false) }
    var reason by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var accepting by remember { mutableStateOf(false) }
    if (r == null) { Page("Factura recibida") { Text("Esta factura ya no está.", color = AppTheme.extra.muted) }; return }
    val info = remember(r.xml) { com.vitrinapos.fiscal.Receptor.readEcf(r.xml) }

    fun answer(approve: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.answerReceivedEcf(r.id, approve, reason) }
                .onSuccess { app.toast(if (approve) "Factura aprobada: se envía al suplidor y a la DGII" else "Factura rechazada: se envía al suplidor y a la DGII"); rejecting = false }
                .onFailure { app.toast(cloudError(it)) }
            busy = false
        }
    }

    Page(r.encf, "${EcfType.of(r.type.toInt()).short} · recibida ${Time.dateTime(r.receivedAt)}") {
        AppCard {
            KeyValue("Suplidor", r.issuerName.ifBlank { "—" })
            KeyValue("RNC", TaxId.format(r.issuerRnc))
            if (r.issuedOn.isNotBlank()) KeyValue("Fecha de emisión", r.issuedOn.replace('-', '/'))
            KeyValue("Subtotal", Money.format(r.subtotal, sym))
            KeyValue("ITBIS", Money.format(r.tax, sym))
            KeyValue("Total", Money.format(r.total, sym), strong = true)
        }
        val lines = info?.lines.orEmpty()
        if (lines.isNotEmpty()) AppCard {
            Text("Detalle", fontSize = 12.sp, color = AppTheme.extra.muted)
            lines.take(8).forEach { l ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text("${l.qty.removeSuffix(".00")} × ${l.name}", Modifier.weight(1f), fontSize = 14.sp)
                    Text(Money.format(l.amount, sym), fontSize = 14.sp)
                }
            }
            if (lines.size > 8) Text("…y ${lines.size - 8} artículos más", fontSize = 13.sp, color = AppTheme.extra.muted)
        }
        AppCard(color = AppTheme.extra.okSoft) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Check, null, tint = AppTheme.extra.ok); Spacer(Modifier.width(8.dp))
                Text("Acuse de recibo enviado al suplidor · firma válida", fontSize = 13.sp)
            }
            if (r.dgiiCheck == "OK") Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Icon(Icons.Rounded.Check, null, tint = AppTheme.extra.ok); Spacer(Modifier.width(8.dp))
                Text("Confirmada con la DGII", fontSize = 13.sp)
            }
        }
        receivedCheck(r.dgiiCheck)?.let { (title, bad) ->
            AppCard(color = if (bad) AppTheme.extra.dangerSoft else AppTheme.extra.warnSoft) {
                Text(title, fontWeight = FontWeight.Bold, color = if (bad) AppTheme.extra.danger else AppTheme.extra.warn)
                Text(
                    if (bad) "La DGII no tiene esta factura como aceptada. Puede ser falsa: revísala con el suplidor antes de pagarla."
                    else "Todavía no se ha confirmado con la DGII que esta factura existe. Se revisa sola; mientras tanto no entra a cuentas por pagar ni al 606.",
                    fontSize = 13.sp,
                )
                if (r.dgiiCheckNote.isNotBlank()) Text(r.dgiiCheckNote, fontSize = 12.sp, color = AppTheme.extra.muted)
                OutlinedButton(onClick = { accepting = true }, enabled = !busy, modifier = Modifier.padding(top = 6.dp).height(44.dp), shape = RoundedCornerShape(12.dp)) {
                    Text("Aceptar de todos modos")
                }
            }
        }
        if (r.dgiiCheck == "MANUAL") Text(r.dgiiCheckNote.ifBlank { "Aceptada sin confirmar con la DGII" }, fontSize = 12.sp, color = AppTheme.extra.muted)
        ReceivedInventoryCard(r, lines.isNotEmpty())
        if (r.status == "PENDING" && app.can(com.vitrinapos.data.Permission.FISCAL)) {
            Text("¿Estás de acuerdo con esta factura?", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { answer(true) }, enabled = !busy, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Aprobar") }
                OutlinedButton(onClick = { rejecting = true }, enabled = !busy, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) {
                    Text("Rechazar", color = MaterialTheme.colorScheme.error)
                }
            }
            Text("La respuesta va firmada al suplidor y con copia a la DGII. Es opcional, pero ayuda a tener tus compras en orden.", fontSize = 12.sp, color = AppTheme.extra.muted)
        } else if (r.status != "PENDING") AppCard(color = if (r.status == "APPROVED") AppTheme.extra.okSoft else AppTheme.extra.dangerSoft) {
            Text(if (r.status == "APPROVED") "La aprobaste" else "La rechazaste", fontWeight = FontWeight.Bold)
            if (r.reason.isNotBlank()) Text("Motivo: ${r.reason}", fontSize = 13.sp)
            Text(
                listOfNotNull(r.answeredBy.takeIf { it.isNotBlank() }, r.answeredAt?.let { Time.dateTime(it) }).joinToString(" · ") + " · " + when (r.answerState) {
                    "SENT" -> "enviada a la DGII" + (if (r.answerNote.isBlank()) " y al suplidor" else "")
                    "ERROR" -> "no se pudo enviar"
                    else -> "enviándose…"
                },
                fontSize = 12.sp, color = AppTheme.extra.muted,
            )
            if (r.answerNote.isNotBlank()) Text(r.answerNote, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
        // Una factura sin el detalle de sus artículos (las de antes): se registra la compra a mano, con su NCF.
        if (lines.isEmpty() && app.allows(Screen.StockEntry()) && r.inventory.isBlank() && r.type in com.vitrinapos.data.EcfEntry.GOODS_TYPES) TextButton(onClick = {
            app.open(stockEntryFor(r))
        }) { Text("Registrar como compra (con su NCF)") }
    }
    if (accepting) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) accepting = false },
        title = { Text("Aceptar sin confirmar") },
        text = {
            Text(
                (if (r.dgiiCheck == "FAILED") "La DGII no confirma esta factura. " else "Esta factura todavía no se ha confirmado con la DGII. ") +
                    "Si la aceptas, entra a cuentas por pagar (si es a crédito) y al 606. Hazlo solo si conoces al suplidor y la compra es real.",
            )
        },
        confirmButton = {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    runCatching { app.repo.acceptReceivedEcfAnyway(r.id) }
                        .onSuccess { app.toast("Factura aceptada"); accepting = false }
                        .onFailure { app.toast(cloudError(it)) }
                    busy = false
                }
            }) { Text("Aceptar de todos modos") }
        },
        dismissButton = { TextButton(onClick = { accepting = false }) { Text("Cancelar") } },
    )
    if (rejecting) com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) rejecting = false },
        title = { Text("Rechazar la factura") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Dile al suplidor por qué. Va firmado y con copia a la DGII.")
                TextInput(reason, { reason = it.take(250) }, "Motivo del rechazo")
            }
        },
        confirmButton = { TextButton(enabled = reason.isNotBlank() && !busy, onClick = { answer(false) }) { Text("Rechazar", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { rejecting = false }) { Text("Cancelar") } },
    )
}


/** En el detalle de una factura recibida: qué pasó con ella en el inventario, y los botones para entrarla o marcarla como gasto. */
@Composable
private fun ReceivedInventoryCard(r: com.vitrinapos.db.EcfReceived, hasLines: Boolean) {
    val app = LocalAppState.current
    val purchase by androidx.compose.runtime.produceState<com.vitrinapos.db.Purchase?>(null, r.purchaseId, r.inventory) { value = app.repo.ecfPurchase(r.id) }
    var expense by remember { mutableStateOf(false) }
    val pu = purchase
    when {
        pu != null -> AppCard(color = AppTheme.extra.okSoft, onClick = { app.open(Screen.PurchaseDetail(pu.id)) }) {
            Text("✓ Entró al inventario · compra #${pu.number}", fontWeight = FontWeight.Bold, color = AppTheme.extra.ok)
            Text("Toca para ver la compra" + (if (r.enteredBy.isNotBlank()) " · la entró ${r.enteredBy}" else ""), fontSize = 13.sp)
        }
        r.inventory == com.vitrinapos.data.EcfEntry.EXPENSE -> AppCard(onClick = { app.open(Screen.EcfGoods(r.id)) }) {
            Text("Es un gasto · ${r.expenseCategory}", fontWeight = FontWeight.Bold)
            Text("Cuenta en Contabilidad y en el 606. No entra al inventario.", fontSize = 13.sp, color = AppTheme.extra.muted)
        }
        r.type !in com.vitrinapos.data.EcfEntry.GOODS_TYPES || r.status == "REJECTED" || !app.can(com.vitrinapos.data.Permission.PURCHASES) -> {}
        else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (hasLines) Button(onClick = { app.open(Screen.EcfGoods(r.id)) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Entrar mercancía", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = { expense = true }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
                Text("Es un gasto, no mercancía")
            }
        }
    }
    if (expense) EcfExpenseDialog(r) { expense = false }
}

// ================= Entrega al cliente (2.4c) =================

/** Cómo va la entrega de una e-CF al receptor electrónico del cliente (null si no aplica). */
private fun deliveryInfo(d: com.vitrinapos.db.EcfDoc): Triple<androidx.compose.ui.graphics.vector.ImageVector, String, Int>? {
    if (d.buyerRnc.isBlank() || d.type.toInt() !in com.vitrinapos.fiscal.Receptor.DELIVERABLE || d.deliveryState == "SKIPPED") return null
    if (d.status != EcfStatus.ACCEPTED && d.status != EcfStatus.CONDITIONAL) return null
    return when (d.deliveryState) {
        "DELIVERED" -> Triple(Icons.Rounded.MarkEmailRead, "Entregada al cliente · acuse de recibo " + (d.deliveryAt?.let { Time.dateTime(it) } ?: "") +
            (d.deliveryNote.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), 1)
        "NOT_ELECTRONIC" -> Triple(Icons.Rounded.Info, "El cliente no es emisor electrónico: dale el ticket o el PDF", 0)
        "NOT_RECEIVED", "ERROR" -> Triple(Icons.Rounded.ErrorOutline, d.deliveryNote.ifBlank { "No se pudo entregar al cliente" }, -1)
        else -> Triple(Icons.Rounded.Schedule, "Entregándose al cliente…", 2)
    }
}

@Composable
private fun deliveryColor(kind: Int) = when (kind) {
    1 -> AppTheme.extra.ok; -1 -> AppTheme.extra.danger; 2 -> MaterialTheme.colorScheme.primary; else -> AppTheme.extra.muted
}

/** Una línea en la lista de Comprobantes. */
@Composable
fun EcfDeliveryLine(d: com.vitrinapos.db.EcfDoc) {
    val (icon, text, kind) = deliveryInfo(d) ?: return
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Icon(icon, null, tint = deliveryColor(kind), modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 12.sp, color = deliveryColor(kind))
    }
}

/** El camino completo en el detalle de la venta: DGII, entrega, acuse y aprobación comercial. */
@Composable
fun EcfDeliveryBlock(d: com.vitrinapos.db.EcfDoc) {
    val info = deliveryInfo(d) ?: return
    val ex = AppTheme.extra
    @Composable fun line(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: androidx.compose.ui.graphics.Color) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
            Icon(icon, null, tint = color, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(6.dp))
            Text(text, fontSize = 13.sp, color = color)
        }
    }
    Divider(Modifier.padding(vertical = 8.dp))
    Text("Entrega al cliente", fontWeight = FontWeight.SemiBold)
    line(Icons.Rounded.Check, "La DGII la aceptó", ex.ok)
    when (d.deliveryState) {
        "DELIVERED" -> {
            line(Icons.Rounded.MarkEmailRead, "Entregada a su servicio de recepción" + (d.deliveryAt?.let { " · ${Time.dateTime(it)}" } ?: ""), ex.ok)
            line(Icons.Rounded.Verified, "Su acuse de recibo: recibida" + (if (d.deliveryNote.isBlank()) " (firma válida)" else " · ${d.deliveryNote}"), ex.ok)
        }
        else -> line(info.first, info.second, deliveryColor(info.third))
    }
    if (d.buyerApproval.isNotBlank()) line(
        if (d.buyerApproval == "APPROVED") Icons.Rounded.ThumbUp else Icons.Rounded.ThumbDown,
        "Aprobación comercial: " + (if (d.buyerApproval == "APPROVED") "aprobada" else "rechazada" + (d.buyerApprovalNote.takeIf { it.isNotBlank() }?.let { " · “$it”" } ?: "")) +
            (d.buyerApprovalAt?.let { " · ${Time.date(it)}" } ?: ""),
        if (d.buyerApproval == "APPROVED") ex.ok else ex.danger,
    )
}

// ================= 2.7c: volver a emitir, anulaciones y avisos =================

/** Se puede volver a emitir: la DGII lo rechazó (o quedó con error), es de una venta y no se reemplazó ya. */
fun canReissue(d: com.vitrinapos.db.EcfDoc) =
    (d.status == EcfStatus.REJECTED || d.status == EcfStatus.ERROR) && d.replacedBy.isBlank() && d.type != 34L && d.type != 33L && (d.saleId ?: 0) > 0 && d.id > 0

/**
 * "Volver a emitir": la venta recibe un comprobante nuevo, con otro número e-NCF y los datos del cliente corregidos.
 * [onDone] recibe el e-NCF nuevo (o null si se canceló).
 */
@Composable
fun ReissueEcfDialog(doc: com.vitrinapos.db.EcfDoc, onDone: (String?) -> Unit) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    var type by remember { mutableStateOf(EcfType.of(doc.type.toInt()).takeIf { it in EcfType.forSale } ?: EcfType.CONSUMO) }
    var rnc by remember { mutableStateOf(doc.buyerRnc) }
    var name by remember { mutableStateOf(doc.buyerName) }
    var busy by remember { mutableStateOf(false) }
    val check = TaxId.check(rnc)
    val needs = type != EcfType.CONSUMO
    val ok = !busy && if (needs) check.valid && name.isNotBlank() else rnc.isBlank() || check.valid
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = { if (!busy) onDone(null) },
        title = { Text("Volver a emitir") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("La venta recibe un comprobante nuevo, con otro número e-NCF. El ${doc.encf} queda como reemplazado.", fontSize = 13.sp)
                if (doc.message.isNotBlank()) Surface(color = AppTheme.extra.dangerSoft, shape = RoundedCornerShape(10.dp)) {
                    Text("La DGII dijo: ${doc.message}", fontSize = 12.sp, color = AppTheme.extra.danger, modifier = Modifier.padding(10.dp))
                }
                Text("Revisa el tipo y los datos del cliente", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(Modifier.touchHorizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EcfType.forSale.forEach { t ->
                        val label = if (t == EcfType.GUBERNAMENTAL) "Gobierno" else t.short
                        com.vitrinapos.ui.components.FlatFilterChip(selected = type == t, onClick = { type = t }, label = { Text("$label ${t.prefix}", fontSize = 12.sp, maxLines = 1) }, shape = RoundedCornerShape(10.dp))
                    }
                }
                TextInput(rnc, { rnc = it }, if (needs) "RNC o cédula del cliente *" else "RNC o cédula (opcional)", keyboard = KeyboardType.Number,
                    error = if (rnc.isNotBlank() && !check.valid) check.message else null)
                TextInput(name, { name = it }, if (needs) "Razón social o nombre *" else "Nombre del cliente")
            }
        },
        confirmButton = {
            Button(enabled = ok, onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    runCatching { app.repo.reissueEcf(doc.id, type.code, rnc, name) }
                        .onSuccess { app.toast("Comprobante nuevo: $it"); onDone(it) }
                        .onFailure { busy = false; app.toast(it.message ?: "No se pudo emitir") }
                }
            }) { Text(if (busy) "Emitiendo…" else "Emitir de nuevo") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = { onDone(null) }) { Text("Cancelar") } },
    )
}

/** Avisos de facturación (certificado y secuencias por vencer o por agotarse) para quien administra la facturación. */
@Composable
fun FiscalAlertCards(onOpen: (() -> Unit)? = null) {
    val app = LocalAppState.current
    if (!app.can(com.vitrinapos.data.Permission.FISCAL)) return
    val ranges by app.repo.fiscalRanges.collectAsState()
    val blocks by app.repo.fiscalBlocks.collectAsState()
    val docs by app.repo.ecfDocs.collectAsState()
    val cert by app.repo.fiscal.certificate.collectAsState()
    val s = app.settings
    val alerts by androidx.compose.runtime.produceState(emptyList<com.vitrinapos.data.FiscalAlert>(), ranges, blocks, docs.size, cert, s.fiscalCloudCert, s.fiscalEnabled) {
        value = runCatching { withContext(app.platform.io) { app.repo.fiscal.alerts() } }.getOrDefault(emptyList())
    }
    alerts.forEach { a ->
        AppCard(onClick = onOpen, color = if (a.danger) AppTheme.extra.dangerSoft else AppTheme.extra.warnSoft) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = if (a.danger) AppTheme.extra.danger else AppTheme.extra.warn, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.title, fontWeight = FontWeight.Bold, color = if (a.danger) AppTheme.extra.danger else AppTheme.extra.warn)
                    Text(a.text, fontSize = 13.sp)
                }
            }
        }
    }
}

/** Números e-NCF anulados ante la DGII (en Secuencias). */
@Composable
private fun EcfVoidsSection() {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val docs by app.repo.ecfDocs.collectAsState()
    var refresh by remember { mutableStateOf(0) }
    val voids by androidx.compose.runtime.produceState(emptyList<com.vitrinapos.db.EcfVoid>(), docs.size, refresh) { value = app.repo.recentEcfVoids() }
    if (voids.isEmpty()) return
    SectionTitle("Números anulados ante la DGII")
    voids.forEach { v ->
        val t = EcfType.of(v.type.toInt())
        val n = v.toNo - v.fromNo + 1
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (n == 1L) Ecf.encf(t, v.fromNo) else "${Ecf.encf(t, v.fromNo)} a ${Ecf.encf(t, v.toNo)}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text("${if (n == 1L) "1 número" else "%,d números".format(n)} · ${EcfVoidReason.label(v.reason)} · ${Time.date(v.createdAt)}", fontSize = 12.sp, color = AppTheme.extra.muted)
                    if (v.message.isNotBlank() && v.status != EcfVoidStatus.DONE) Text(v.message, fontSize = 12.sp, color = if (v.status == EcfVoidStatus.ERROR) AppTheme.extra.danger else AppTheme.extra.muted, maxLines = 3)
                }
                Column(horizontalAlignment = Alignment.End) {
                    val (fg, bg) = when (v.status) {
                        EcfVoidStatus.DONE -> AppTheme.extra.ok to AppTheme.extra.okSoft
                        EcfVoidStatus.ERROR -> AppTheme.extra.danger to AppTheme.extra.dangerSoft
                        else -> AppTheme.extra.warn to AppTheme.extra.warnSoft
                    }
                    com.vitrinapos.ui.components.Pill(EcfVoidStatus.label(v.status), fg, bg)
                    if (v.status == EcfVoidStatus.ERROR && app.can(com.vitrinapos.data.Permission.FISCAL)) TextButton(onClick = {
                        scope.launch { runCatching { app.repo.retryEcfVoid(v.id) }.onSuccess { refresh++; app.toast("Se vuelve a enviar") }.onFailure { app.toast(it.message ?: "No se pudo") } }
                    }) { Text("Reintentar", fontSize = 12.sp) }
                }
            }
        }
    }
    Text("Son números que nunca se usaron ni se enviaron. Según la DGII se anulan con el formato ANECF y ya no se pueden usar.", fontSize = 12.sp, color = AppTheme.extra.muted)
}
