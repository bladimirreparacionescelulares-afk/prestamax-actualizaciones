@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppInfo
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.CERT_REMIND_KEY
import com.vitrinapos.data.CertTestCase
import com.vitrinapos.data.CertTestSet
import com.vitrinapos.data.CertTests
import com.vitrinapos.data.CertWizard
import com.vitrinapos.data.CloudCert
import com.vitrinapos.data.FiscalSteps
import com.vitrinapos.data.Money
import com.vitrinapos.data.Time
import com.vitrinapos.fiscal.DgiiEnv
import com.vitrinapos.fiscal.Ecf
import com.vitrinapos.fiscal.EcfIssued
import com.vitrinapos.fiscal.EcfType
import com.vitrinapos.fiscal.TaxId
import com.vitrinapos.pdf.DocPdf
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import com.vitrinapos.ui.components.touchVerticalScroll

private const val REVIEW_KEY = "cert.review"
private val reviewJson = Json { ignoreUnknownKeys = true }

/** Lo que comparten los pasos del asistente. */
private class Wiz(
    val app: AppState,
    val scope: CoroutineScope,
    val wide: Boolean,
    val marked: Set<String>,
    val steps: List<CertWizard.Step>,
    val hasCert: Boolean,
    val review: CertWizard.Review?,
    val setReview: (CertWizard.Review) -> Unit,
    val go: (Int) -> Unit,
    val s: com.vitrinapos.data.AppSettings,
) {
    val cloud get() = app.repo.fiscal.cloudMode
    fun mark(key: String, on: Boolean) = scope.launch {
        app.repo.updateSettings { st -> st.copy(fiscalSteps = FiscalSteps.format(FiscalSteps.parse(st.fiscalSteps).let { if (on) it + key else it - key })) }
    }
    fun openUrl(url: String) { if (!app.platform.openUrl(url)) app.toast("Abre $url en el navegador") }
}

/** Asistente de certificación con la DGII: 9 pasos; en la computadora con barra lateral, en el celular como lista. */
@Composable
fun FiscalWizardScreen(start: Int? = null) {
    val app = LocalAppState.current
    val s = app.settings
    val scope = rememberSafeScope()
    val cert by app.repo.fiscal.certificate.collectAsState()
    val cloud = app.repo.fiscal.cloudMode
    val cc = remember(s.fiscalCloudCert) { CloudCert.parse(s.fiscalCloudCert) }
    val hasCert = if (cloud) cc != null else cert != null
    val marked = FiscalSteps.parse(s.fiscalSteps)
    val missing = app.repo.fiscal.missing(s)
    val emitterOk = missing.none { it.startsWith("RNC") || it.startsWith("Razón") || it.startsWith("Dirección") }
    var review by remember { mutableStateOf<CertWizard.Review?>(null) }
    LaunchedEffect(Unit) {
        review = withContext(app.platform.io) {
            runCatching { app.repo.metaGet(REVIEW_KEY)?.takeIf { it.isNotBlank() }?.let { reviewJson.decodeFromString(CertWizard.Review.serializer(), it) } }.getOrNull()
        }
    }
    val steps = CertWizard.steps(CertWizard.Input(marked, emitterOk, hasCert, if (cloud) cc?.notAfter else cert?.notAfter, DgiiEnv.of(s.fiscalEnv), review))
    var sel by remember { mutableStateOf(start) }
    val done = CertWizard.doneCount(steps)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 860.dp
        val current = sel ?: if (wide) CertWizard.current(steps) else null
        val w = Wiz(app, scope, wide, marked, steps, hasCert, review, { r ->
            review = r
            scope.launch { withContext(app.platform.io) { runCatching { app.repo.metaPut(REVIEW_KEY, reviewJson.encodeToString(CertWizard.Review.serializer(), r)) } } }
        }, { sel = it }, s)
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(
                if (!wide && current != null) steps[current - 1].title else "Certificación DGII",
                subtitle = if (!wide && current != null) "Paso $current de 9" else "$done de 9 listos · tu avance se guarda solo",
                onBack = { if (!wide && sel != null) sel = null else app.back() },
            )
            if (wide) Row(Modifier.fillMaxSize()) {
                WizSidebar(steps, current ?: 1, done) { sel = it }
                Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 18.dp)) {
                    Column(Modifier.widthIn(max = 980.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { StepBody(w, current ?: 1) }
                }
            } else if (current == null) {
                Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(99.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                        if (done > 0) Box(Modifier.fillMaxWidth(done / 9f).fillMaxHeight().clip(RoundedCornerShape(99.dp)).background(MaterialTheme.colorScheme.primary))
                    }
                    steps.forEach { st -> PhoneStepCard(st) { sel = st.n } }
                }
            } else {
                Column(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StepBody(w, current)
                }
            }
        }
    }
}

// ---------------- Barra lateral y lista ----------------

@Composable
private fun WizSidebar(steps: List<CertWizard.Step>, current: Int, done: Int, onPick: (Int) -> Unit) {
    val brand = MaterialTheme.colorScheme.primary
    Column(Modifier.width(280.dp).fillMaxHeight().background(brand).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 18.dp)) {
        Text("Paso $current de 9", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(99.dp)).background(Color.White.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxWidth(done / 9f).fillMaxHeight().clip(RoundedCornerShape(99.dp)).background(Color.White))
        }
        Spacer(Modifier.height(16.dp))
        steps.forEach { st ->
            val on = st.n == current
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (on) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable { onPick(st.n) }.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                val (bg, fg, label) = when (st.state) {
                    CertWizard.State.DONE -> Triple(Color.White.copy(alpha = 0.25f), Color.White, "✓")
                    CertWizard.State.WAIT -> Triple(Color(0xFFFFD98A), Color(0xFF6B4A07), "!")
                    else -> if (on) Triple(Color.White, brand, "${st.n}") else Triple(Color.Transparent, Color.White, "${st.n}")
                }
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(bg)
                        .then(if (bg == Color.Transparent) Modifier.border(2.dp, Color.White.copy(alpha = 0.55f), CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) { Text(label, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).then(if (st.state == CertWizard.State.LOCKED) Modifier.background(Color.Transparent) else Modifier)) {
                    val alpha = if (st.state == CertWizard.State.LOCKED) 0.6f else 1f
                    Text(st.title, color = Color.White.copy(alpha = alpha), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(st.hint, color = Color.White.copy(alpha = 0.8f * alpha), fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PhoneStepCard(st: CertWizard.Step, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val wait = st.state == CertWizard.State.WAIT
    AppCard(Modifier.fillMaxWidth(), onClick = onClick, color = if (wait) ex.warnSoft else MaterialTheme.colorScheme.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (bg, fg, label) = when (st.state) {
                CertWizard.State.DONE -> Triple(ex.okSoft, ex.ok, "✓")
                CertWizard.State.WAIT -> Triple(Color.White, ex.warn, "!")
                CertWizard.State.NOW -> Triple(MaterialTheme.colorScheme.primary, Color.White, "${st.n}")
                else -> Triple(MaterialTheme.colorScheme.surfaceVariant, ex.muted, "${st.n}")
            }
            Box(Modifier.size(30.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
                Text(label, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(st.title, fontWeight = FontWeight.Bold)
                Text(st.hint, fontSize = 12.sp, color = ex.muted)
            }
            when (st.state) {
                CertWizard.State.LOCKED -> Icon(Icons.Rounded.Lock, "Necesita el certificado", tint = ex.muted, modifier = Modifier.size(18.dp))
                CertWizard.State.WAIT -> Text("Cómo sacarlo", color = ex.warn, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                else -> {}
            }
        }
    }
}

// ---------------- Piezas comunes ----------------

@Composable
private fun StepTitle(w: Wiz, title: String, sub: String, action: (@Composable () -> Unit)? = null) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            if (w.wide) Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = AppTheme.extra.muted, fontSize = 14.sp)
        }
        if (action != null) { Spacer(Modifier.width(10.dp)); action() }
    }
}

/** Dos tarjetas lado a lado en la computadora; una debajo de otra en el celular. */
@Composable
private fun Pair2(w: Wiz, a: @Composable ColumnScope.() -> Unit, b: @Composable ColumnScope.() -> Unit) {
    if (w.wide) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard(Modifier.weight(1f)) { a() }
        AppCard(Modifier.weight(1f)) { b() }
    } else {
        AppCard(Modifier.fillMaxWidth()) { a() }
        AppCard(Modifier.fillMaxWidth()) { b() }
    }
}

@Composable
private fun CardTitle(t: String) { Text(t, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(bottom = 4.dp)) }

@Composable
private fun CheckRow(level: CertWizard.Level?, title: String, detail: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val ex = AppTheme.extra
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        val (bg, fg, label) = when (level) {
            CertWizard.Level.OK -> Triple(ex.okSoft, ex.ok, "✓")
            CertWizard.Level.WARN -> Triple(ex.warnSoft, ex.warn, "!")
            CertWizard.Level.FAIL -> Triple(ex.dangerSoft, ex.danger, "✕")
            null -> Triple(MaterialTheme.colorScheme.surfaceVariant, ex.muted, "○")
        }
        Box(Modifier.size(24.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Text(label, color = fg, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp)
            if (detail.isNotBlank()) Text(detail, fontSize = 12.sp, color = ex.muted)
        }
        if (action != null && onAction != null) OutlinedButton(onClick = onAction, shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), modifier = Modifier.height(34.dp)) { Text(action, fontSize = 13.sp) }
    }
}

/** Un paso que se hace en la página de la DGII: se marca cuando ya se hizo. */
@Composable
private fun MarkRow(w: Wiz, key: String, title: String, detail: String, doneLabel: String) {
    val on = key in w.marked
    CheckRow(if (on) CertWizard.Level.OK else null, title, detail, if (on) "Deshacer" else doneLabel) { w.mark(key, !on) }
}

@Composable
private fun CopyRow(label: String, value: String) {
    val app = LocalAppState.current
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { clip.setText(androidx.compose.ui.text.AnnotatedString(value)); app.toastCopied("Copiado: $label") }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 12.sp, color = AppTheme.extra.muted)
            Text(value, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ContentCopy, "Copiar $label", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Actions(w: Wiz, content: @Composable RowScope.() -> Unit) {
    if (w.wide) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) { content() }
    else FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { content() } }
}

@Composable
private fun Next(w: Wiz, label: String, to: Int) {
    Button(onClick = { w.go(to) }, shape = RoundedCornerShape(12.dp)) {
        Text(label); Spacer(Modifier.width(6.dp)); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
    }
}

@Composable
private fun OfvButton(w: Wiz, label: String = "Abrir la Oficina Virtual") {
    OutlinedButton(onClick = { w.openUrl(URL_OFV) }, shape = RoundedCornerShape(12.dp)) {
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(label)
    }
}

/** Aviso de que falta el certificado, con dónde sacarlo. */
@Composable
private fun CertMissing(w: Wiz, full: Boolean) {
    val ex = AppTheme.extra
    AppCard(Modifier.fillMaxWidth(), color = ex.warnSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Key, null, tint = ex.warn, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
            Text(if (full) "Aún no tienes el certificado digital" else "Te falta el certificado digital (lo necesitas desde el paso 4)", fontWeight = FontWeight.Bold, color = ex.warn)
        }
        @Composable fun num(n: Int, text: @Composable () -> Unit) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.size(26.dp).clip(CircleShape).background(Color.White).border(1.5.dp, ex.warn.copy(alpha = 0.35f), CircleShape), contentAlignment = Alignment.Center) {
                    Text("$n", color = ex.warn, fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                }
                Spacer(Modifier.width(10.dp)); Column(Modifier.weight(1f)) { text() }
            }
        }
        num(1) {
            Text("Dónde sacarlo: en una entidad autorizada por INDOTEL. Hoy son tres: Viafirma (Avansi), Digifirma (Cámara de Comercio y Producción de Santo Domingo) y Novofirma.", fontSize = 14.sp)
            Text("Se tramita en línea, con tu cédula.", fontSize = 12.sp, color = ex.muted)
        }
        num(2) {
            Text("Qué pedir: “Certificado digital para procedimiento tributario”, a nombre del dueño o del representante, en archivo .p12 (o .pfx) con su contraseña.", fontSize = 14.sp)
            if (full) Text("Esa persona debe aparecer en el RNC del negocio como representante, socio, administrador, contador o apoderado. El certificado gratis de la DGII solo sirve en su facturador.", fontSize = 12.sp, color = ex.muted)
        }
        num(3) { Text("Cuando lo tengas: lo subes aquí en el paso 2. Nunca lo envíes por WhatsApp ni por correo.", fontSize = 14.sp) }
        if (full) FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Viafirma (Avansi)" to URL_VIAFIRMA, "Digifirma" to URL_DIGIFIRMA, "Novofirma" to URL_NOVOFIRMA).forEach { (n, u) ->
                OutlinedButton(onClick = { w.openUrl(u) }, shape = RoundedCornerShape(10.dp)) {
                    Text(n, fontSize = 13.sp); Spacer(Modifier.width(4.dp)); Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(14.dp))
                }
            }
        }
    }
}

@Composable
private fun StepBody(w: Wiz, n: Int) {
    when (n) {
        1 -> StepBefore(w)
        2 -> StepCert(w)
        3 -> StepReview(w)
        4 -> StepTests(w)
        5 -> StepApprovals(w)
        6 -> StepPrinted(w)
        7 -> StepUrls(w)
        8 -> StepSworn(w)
        else -> StepProd(w)
    }
}

// ---------------- 1. Antes de empezar ----------------

@Composable
private fun StepBefore(w: Wiz) {
    val app = w.app
    val s = w.s
    val e = app.repo.fiscal.emitter(s)
    val idOk = TaxId.check(e.rnc).valid || (s.fiscalKind == "FISICA" && e.rnc.length == 11)
    StepTitle(w, "Antes de empezar", "Te guiamos paso a paso. Lo que no depende del certificado lo puedes adelantar desde hoy.") {
        if (w.wide) OfvButton(w)
    }
    if (!w.hasCert) CertMissing(w, full = false)
    Pair2(w, {
        CardTitle("Lo que ya comprobamos")
        if (idOk) CheckRow(CertWizard.Level.OK, "${if (e.rnc.length == 11) "Cédula" else "RNC"} ${TaxId.format(e.rnc)}", "Número válido (dígito verificador correcto)")
        else CheckRow(CertWizard.Level.FAIL, "Falta el RNC del negocio", "Como aparece en la DGII", "Corregir") { app.open(Screen.FiscalEmitter) }
        if (e.name.isNotBlank()) CheckRow(CertWizard.Level.OK, "Razón social", e.name)
        else CheckRow(CertWizard.Level.FAIL, "Falta la razón social", "Exactamente como en el RNC", "Corregir") { app.open(Screen.FiscalEmitter) }
        if (e.address.isNotBlank()) CheckRow(CertWizard.Level.OK, "Dirección del negocio", e.address)
        else CheckRow(CertWizard.Level.WARN, "Falta la dirección del negocio", "Sale en cada comprobante", "Corregir") { app.open(Screen.FiscalEmitter) }
        MarkRow(w, FiscalSteps.OFV_ACCESS, "Entrar a la Oficina Virtual (OFV)", "Con el usuario y la clave de la DGII del negocio", "Ya entré")
        MarkRow(w, FiscalSteps.SIGNER_ROLE, "Usuario administrador de e-CF",
            if (s.fiscalKind == "JURIDICA") "En la OFV: asígnalo y delega Firmante y Aprobador comercial a la persona del certificado" else "En la OFV: Facturación electrónica → asígnate como Firmante y Aprobador comercial", "Ya lo hice")
        MarkRow(w, FiscalSteps.REQUEST_SENT, "Solicitud para ser emisor electrónico", "Formulario de postulación en la OFV (abajo, los datos)", "Ya la envié")
    }, {
        CardTitle("Datos para el formulario de la OFV")
        Text("Tócalos para copiarlos tal cual.", fontSize = 13.sp, color = AppTheme.extra.muted)
        CopyRow("Tipo de software", "EXTERNO (de un proveedor)")
        CopyRow("Nombre del software", "Vitrina POS")
        CopyRow("Versión", AppInfo.VERSION)
        val rnc = TaxId.digits(s.fiscalRnc)
        if (w.cloud && (rnc.length == 9 || rnc.length == 11)) {
            val base = CertWizard.receptorBase(app.graph.cloudUrl, rnc)
            CopyRow("URL de recepción", "$base/fe/recepcion/api/ecf")
            CopyRow("URL de aprobación comercial", "$base/fe/aprobacioncomercial/api/ecf")
            CopyRow("URL de autenticación", "$base/fe/autenticacion/api/semilla")
        } else Text(
            if (!w.cloud) "Las direcciones de recepción y aprobación comercial necesitan la nube (Trabajo en red → En la nube)."
            else "Las direcciones aparecen cuando pongas el RNC del negocio.", fontSize = 12.sp, color = AppTheme.extra.warn,
        )
    })
    Actions(w) {
        if (!w.wide) OfvButton(w, "Abrir la OFV")
        if (!w.hasCert) OutlinedButton(onClick = { w.go(2) }, shape = RoundedCornerShape(12.dp)) { Text("Ya tengo el certificado") }
        Next(w, "Hacer la revisión previa", 3)
    }
}

// ---------------- 2. Certificado ----------------

@Composable
private fun StepCert(w: Wiz) {
    val app = w.app
    val s = w.s
    val ex = AppTheme.extra
    if (!w.hasCert) {
        StepTitle(w, "Certificado digital", "Con él se firman los comprobantes. Lo compras una vez al año en una entidad autorizada.")
        CertMissing(w, full = true)
        AppCard(Modifier.fillMaxWidth()) {
            CardTitle("Mientras tanto")
            CheckRow(if (CertWizard.REVIEW in w.marked) CertWizard.Level.OK else null, "Revisión previa", "Se hace sin certificado", if (CertWizard.REVIEW in w.marked) null else "Hacerla") { w.go(3) }
            CheckRow(if (FiscalSteps.REQUEST_SENT in w.marked) CertWizard.Level.OK else null, "Datos del formulario de la OFV", "Listos para copiar", "Abrir") { w.go(1) }
        }
        Actions(w) {
            OutlinedButton(onClick = {
                w.scope.launch {
                    withContext(app.platform.io) { runCatching { app.repo.metaPut(CERT_REMIND_KEY, (Time.now() + 3 * 86_400_000L).toString()) } }
                    app.toast("Te lo recordamos en 3 días en el inicio")
                }
            }, shape = RoundedCornerShape(12.dp)) { Text("Recordármelo en 3 días") }
            Button(onClick = { app.open(Screen.FiscalCert) }, shape = RoundedCornerShape(12.dp)) { Text("Ya lo tengo: subir certificado") }
        }
        return
    }
    val cc = remember(s.fiscalCloudCert) { CloudCert.parse(s.fiscalCloudCert) }
    val local by app.repo.fiscal.certificate.collectAsState()
    val holder = if (w.cloud) cc?.holder else local?.holder
    val holderId = if (w.cloud) cc?.holderId else local?.holderId
    val issuer = if (w.cloud) cc?.issuer else local?.issuer
    val notAfter = (if (w.cloud) cc?.notAfter else local?.notAfter) ?: 0L
    var testing by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    StepTitle(w, "Certificado digital", if (w.cloud) "Guardado en tu nube: sirve para todas tus cajas." else "Guardado en este equipo.")
    Pair2(w, {
        CardTitle("Certificado válido")
        KeyValue("Titular", holder ?: "")
        if (!holderId.isNullOrBlank()) KeyValue("Identificación", TaxId.format(holderId))
        KeyValue("Emitido por", issuer ?: "")
        val days = ((notAfter - Time.now()) / 86_400_000L).toInt()
        KeyValue("Válido hasta", Time.date(notAfter), valueColor = if (days < 30) ex.danger else Color.Unspecified)
        if (days < 30) Text(if (days < 0) "Venció: renuévalo para seguir." else "Vence en $days días: renuévalo a tiempo.", fontSize = 12.sp, color = ex.danger)
        if (holderId?.length == 9) Text("Ojo: la DGII pide un certificado de persona física. Este parece de empresa.", fontSize = 12.sp, color = ex.warn)
    }, {
        CardTitle("Pruebas")
        CheckRow(CertWizard.Level.OK, "La contraseña abre el certificado", "")
        CheckRow(CertWizard.Level.OK, "Firma de prueba correcta", "")
        val t = test
        if (t == null) CheckRow(null, "La DGII acepta la firma", "Pide una sesión al ambiente de ${DgiiEnv.of(s.fiscalEnv).title}", if (testing) "Probando…" else "Probar") {
            if (testing) return@CheckRow
            testing = true
            w.scope.launch {
                test = runCatching {
                    if (w.cloud) app.graph.cloud?.testDgii()?.message ?: error("Sin conexión con la nube")
                    else withContext(app.platform.io) { app.repo.fiscal.testConnection() }
                }.fold({ true to it }, { false to (it.message ?: "No se pudo probar") })
                testing = false
            }
        } else CheckRow(if (t.first) CertWizard.Level.OK else CertWizard.Level.FAIL, if (t.first) "La DGII aceptó la firma" else "La DGII no aceptó la firma", t.second,
            "Repetir") { test = null }
        if (w.cloud) CheckRow(CertWizard.Level.OK, "Guardado cifrado en tu nube", "Nadie más ve la contraseña")
    })
    Text("Te avisamos 30 días antes de que venza para que lo renueves a tiempo.", fontSize = 12.sp, color = ex.muted)
    Actions(w) {
        OutlinedButton(onClick = { app.open(Screen.FiscalCert) }, shape = RoundedCornerShape(12.dp)) { Text("Reemplazar o renovar") }
        Next(w, if (CertWizard.REVIEW in w.marked) "Seguir al set de pruebas" else "Seguir a la revisión previa", if (CertWizard.REVIEW in w.marked) 4 else 3)
    }
}

// ---------------- 3. Revisión previa ----------------

@Composable
private fun StepReview(w: Wiz) {
    val app = w.app
    val ex = AppTheme.extra
    var busy by remember { mutableStateOf(false) }
    fun run() {
        if (busy) return
        busy = true
        w.scope.launch {
            val s = app.settingsNow
            val r = runCatching {
                withContext(app.platform.io) {
                    val local = (if (w.cloud) runCatching { app.graph.cloud?.certReview() }.getOrNull() else null)
                        ?: CertWizard.reviewLocal(s, app.repo.fiscal.emitter(s), Time.now())
                    val net = CertWizard.reviewNetwork(if (w.cloud) app.graph.cloudUrl else null, s.fiscalRnc, w.hasCert)
                    CertWizard.Review(local + net, Time.now())
                }
            }
            busy = false
            r.onSuccess { rv ->
                w.setReview(rv)
                val clean = rv.fails == 0 && rv.warns == 0
                if (clean != (CertWizard.REVIEW in w.marked)) w.mark(CertWizard.REVIEW, clean)
                app.toast(if (clean) "Todo bien: ${rv.checks.size} de ${rv.checks.size}" else "Hay ${rv.fails + rv.warns} cosas por corregir")
            }.onFailure { app.toast(it.message ?: "No se pudo revisar") }
        }
    }
    StepTitle(w, "Revisión previa", "Armamos un ensayo de cada tipo de comprobante y lo revisamos con las reglas de la DGII. Así llegas a las pruebas sin sorpresas.") {
        Button(onClick = { run() }, enabled = !busy, shape = RoundedCornerShape(12.dp)) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White) else Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
            if (w.wide) { Spacer(Modifier.width(6.dp)); Text(if (w.review == null) "Revisar ahora" else "Revisar de nuevo") }
        }
    }
    val r = w.review
    if (r == null) {
        AppCard(Modifier.fillMaxWidth()) {
            Text("Qué se revisa", fontWeight = FontWeight.Bold)
            listOf(
                "Los datos del negocio que pide la DGII.",
                "Un ensayo de cada tipo de e-CF (31, 32, 33, 34, 41, 43 y 45) y del resumen de consumo, revisado con los esquemas oficiales de la DGII.",
                "Que los impuestos y redondeos cuadren al centavo.",
                "Que tus servicios en la nube respondan y que la DGII conteste.",
            ).forEach { Text("• $it", fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
            Text("No se envía nada a la DGII.", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
            Button(onClick = { run() }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(48.dp), shape = RoundedCornerShape(12.dp)) {
                Text(if (busy) "Revisando…" else "Hacer la revisión previa", fontWeight = FontWeight.Bold)
            }
        }
        return
    }
    val stats = listOf(
        Triple("Revisiones", "${r.checks.size}", Color.Unspecified), Triple("Bien", "${r.ok}", ex.ok),
        Triple("Por corregir", "${r.fails + r.warns}", if (r.fails + r.warns > 0) ex.warn else ex.muted), Triple("Enviado a la DGII", "Nada", ex.muted),
    )
    if (w.wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        stats.forEach { (k, v, c) -> AppCard(Modifier.weight(1f)) { Text(k, fontSize = 12.sp, color = ex.muted); Text(v, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c) } }
    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.take(3).forEach { (k, v, c) -> AppCard(Modifier.weight(1f)) { Text(k, fontSize = 11.sp, color = ex.muted, maxLines = 1); Text(v, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c) } }
    }
    fun fix(f: String?): (() -> Unit)? = when (f) {
        CertWizard.Fix.EMITTER -> ({ app.open(Screen.FiscalEmitter) })
        CertWizard.Fix.TAX -> ({ app.open(Screen.Settings) })
        CertWizard.Fix.CLOUD -> ({ app.open(if (w.cloud) Screen.FiscalServices else Screen.Network) })
        CertWizard.Fix.CERT -> ({ w.go(2) })
        else -> null
    }
    Pair2(w, {
        CardTitle("Tus datos y comprobantes")
        r.checks.filter { it.group == CertWizard.GROUP_DATA }.forEach { c ->
            val f = fix(c.fix)
            CheckRow(c.level, c.title, c.detail, if (f != null && c.level != CertWizard.Level.OK) "Corregir" else null, f)
        }
    }, {
        CardTitle("Tu nube, lista para la DGII")
        r.checks.filter { it.group == CertWizard.GROUP_CLOUD }.forEach { c ->
            val f = fix(c.fix)
            CheckRow(c.level, c.title, c.detail, if (f != null && c.level != CertWizard.Level.OK) "Corregir" else null, f)
        }
    })
    Text("Revisado ${Time.dateTime(r.at)}. Corrige lo que falte y vuelve a revisar.", fontSize = 12.sp, color = ex.muted)
    Actions(w) { Next(w, if (w.hasCert) "Seguir al set de pruebas" else "Seguir: certificado", if (w.hasCert) 4 else 2) }
}

// ---------------- 4 y 5. Pruebas con la DGII ----------------

@Composable
private fun StepTests(w: Wiz) {
    StepTitle(w, "Set de pruebas", "En el portal de certificación de la DGII: “Pruebas de datos e-CF”. Subes su Excel y Vitrina arma, firma y envía cada caso.")
    AppCard(Modifier.fillMaxWidth(), color = AppTheme.extra.warnSoft) {
        Text("⚠ Descarga el Excel del portal una sola vez: cada descarga nueva cambia los datos y las pruebas ya enviadas dejan de valer.", fontSize = 13.sp, color = AppTheme.extra.warn)
    }
    TestSetPanel(w, CertTests.ECF, FiscalSteps.TESTS_DONE)
    SimulationPanel(w)
    AppCard(Modifier.fillMaxWidth()) {
        MarkRow(w, FiscalSteps.TESTS_DONE, "Set de pruebas terminado", "Cuando el portal lo marque como completado (luego siguen las pruebas de simulación)", "Ya lo terminé")
    }
    Actions(w) { Next(w, "Seguir: aprobaciones comerciales", 5) }
}

@Composable
private fun StepApprovals(w: Wiz) {
    StepTitle(w, "Aprobaciones comerciales", "En el portal: “Pruebas de datos aprobación comercial”. Aquí tu negocio hace de comprador y acepta o rechaza facturas.")
    TestSetPanel(w, CertTests.ACECF, CertWizard.APPROVALS)
    AppCard(Modifier.fillMaxWidth()) { MarkRow(w, CertWizard.APPROVALS, "Aprobaciones comerciales enviadas", "Cuando el portal lo marque como completado", "Ya lo terminé") }
    Actions(w) { Next(w, "Seguir: representación impresa", 6) }
}

/**
 * Pruebas de simulación del portal: un comprobante de cada tipo hecho desde Vitrina, en el ambiente de Certificación.
 * Cada fila se marca sola con el último comprobante de ese tipo emitido en Certificación.
 */
@Composable
private fun SimulationPanel(w: Wiz) {
    val app = w.app
    val ex = AppTheme.extra
    val docs by app.repo.ecfDocs.collectAsState()
    val env = DgiiEnv.of(w.s.fiscalEnv)
    val cert = docs.filter { it.env == DgiiEnv.CERT.name || (it.env.isBlank() && env == DgiiEnv.CERT) }
    data class Sim(val code: String, val title: String, val how: String, val match: (com.vitrinapos.db.EcfDoc) -> Boolean, val go: () -> Unit)
    val sims = listOf(
        Sim("31", "Crédito fiscal", "Una venta a un cliente con RNC", { it.type == 31L }) { app.selectTab(Screen.Pos) },
        Sim("32", "Consumo de RD$250 mil o más", "Una venta grande con la cédula del cliente", { it.type == 32L && it.total >= Ecf.RFCE_LIMIT }) { app.selectTab(Screen.Pos) },
        Sim("32", "Consumo menor de RD$250 mil", "Una venta normal (va como resumen)", { it.type == 32L && it.total < Ecf.RFCE_LIMIT }) { app.selectTab(Screen.Pos) },
        Sim("41", "Compras", "Cuentas por pagar → Compra sin comprobante", { it.type == 41L }) { app.open(Screen.PurchaseEcf) },
        Sim("43", "Gastos menores", "Caja → Gasto con su E43", { it.type == 43L }) { app.open(Screen.Cash) },
        Sim("45", "Gubernamental", "Una venta a una institución del Estado", { it.type == 45L }) { app.selectTab(Screen.Pos) },
        Sim("33", "Nota de débito", "En una venta ya aceptada: Nota de débito", { it.type == 33L }) { app.open(Screen.SalesHistory) },
        Sim("34", "Nota de crédito", "En una venta ya aceptada: Devolver", { it.type == 34L }) { app.open(Screen.SalesHistory) },
    )
    val done = sims.count { sm -> cert.any { sm.match(it) && (it.status == com.vitrinapos.data.EcfStatus.ACCEPTED || it.status == com.vitrinapos.data.EcfStatus.CONDITIONAL) } }
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                CardTitle("Pruebas de simulación ($done de ${sims.size})")
                Text("Después del set: un comprobante de cada tipo que pediste, hecho desde Vitrina como si fuera real. Omite los tipos que no pediste.", fontSize = 13.sp, color = ex.muted)
            }
        }
        Spacer(Modifier.height(8.dp))
        if (env != DgiiEnv.CERT) Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Para hacerlas, el ambiente tiene que estar en Certificación (hoy: ${env.title}).", fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { w.scope.launch { app.repo.updateSettings { it.copy(fiscalEnv = DgiiEnv.CERT.name) }; app.toast("Ambiente: Certificación") } }) { Text("Cambiar") }
        } else Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ex.warnSoft).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("⚠ Ambiente en Certificación: las ventas no tienen validez fiscal.", fontSize = 13.sp, color = ex.warn, modifier = Modifier.weight(1f))
            TextButton(onClick = { w.scope.launch { app.repo.updateSettings { it.copy(fiscalEnv = DgiiEnv.TEST.name) }; app.toast("Ambiente: Pruebas") } }) { Text("Volver a Pruebas") }
        }
        sims.forEachIndexed { i, sm ->
            if (i > 0) HorizontalDivider(color = ex.line)
            val last = cert.filter(sm.match).maxByOrNull { it.signedAt }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(sm.code, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(30.dp))
                Column(Modifier.weight(1f)) {
                    Text(sm.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(last?.let { "${it.encf} · ${Time.dateTime(it.signedAt)}" } ?: sm.how, fontSize = 12.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (last != null) EcfStatusPill(last.status)
                else OutlinedButton(onClick = sm.go, enabled = env == DgiiEnv.CERT, shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(34.dp)) { Text("Hacerla", fontSize = 13.sp) }
            }
        }
        Text("Orden que pide la DGII: primero 31, 32, 41, 43 y 45; después 33 y 34 sobre comprobantes ya aceptados. Al terminar, vuelve el ambiente a Pruebas o a Producción.",
            fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Solo para las capturas de pantalla de las pruebas: un set ya cargado, sin nube. */
internal object CertTestPreview { var sets: Map<String, CertTestSet> = emptyMap() }

/** Subir el Excel del portal, ver cada caso y enviarlos (la nube firma y envía al ambiente de Certificación). */
@Composable
private fun TestSetPanel(w: Wiz, kind: String, doneKey: String) {
    val app = w.app
    val ex = AppTheme.extra
    val files = com.vitrinapos.platform.rememberFileExchange()
    val preview = CertTestPreview.sets[kind]
    if (!w.cloud && preview == null) {
        AppCard(Modifier.fillMaxWidth(), color = ex.warnSoft) {
            Text("Esta parte se hace con la nube", fontWeight = FontWeight.Bold)
            Text("La nube firma con tu certificado y habla con la DGII. Actívala en Trabajo en red → En la nube.", fontSize = 13.sp)
        }
        return
    }
    var set by remember { mutableStateOf(preview) }
    var loaded by remember { mutableStateOf(preview != null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun refresh() { runCatching { app.graph.cloud?.certTestState(kind) }.onSuccess { set = it }; loaded = true }
    LaunchedEffect(kind) { if (preview == null) refresh() }
    // Mientras la nube envía, se pregunta cada 3 segundos.
    val running = set?.running == true
    LaunchedEffect(running) { while (set?.running == true) { kotlinx.coroutines.delay(3_000); refresh() } }
    // Todo aceptado: el paso queda marcado.
    val s = set
    LaunchedEffect(s?.accepted, s?.cases?.size) { if (s != null && s.cases.isNotEmpty() && s.accepted == s.cases.size && doneKey !in w.marked) w.mark(doneKey, true) }
    fun send(mode: String) {
        if (busy) return
        busy = true
        w.scope.launch {
            runCatching { app.graph.cloud?.certTestSend(kind, mode) ?: error("Sin conexión con la nube") }
                .onSuccess { set = it; error = null }.onFailure { error = it.message }
            busy = false
        }
    }
    fun upload() {
        var bytes: ByteArray? = null
        files.open(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "text/csv", "application/octet-stream", "*/*"), read = { bytes = it.readBytes() }) { ok ->
            val b = bytes
            if (!ok || b == null) return@open
            busy = true
            w.scope.launch {
                runCatching { app.graph.cloud?.certTestUpload(if (kind == CertTests.ECF) "SetDePruebas.xlsx" else "AprobacionComercial.xlsx", b) ?: error("Sin conexión con la nube") }
                    .onSuccess { set = it; error = null; app.toast("Archivo revisado: ${it?.cases?.size ?: 0} casos") }
                    .onFailure { error = it.message }
                busy = false
            }
        }
    }
    if (!loaded) { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }; return }
    error?.let { e -> AppCard(Modifier.fillMaxWidth(), color = ex.dangerSoft) { Text(e, color = ex.danger, fontSize = 13.sp) } }
    if (s == null) {
        AppCard(Modifier.fillMaxWidth()) {
            CardTitle(if (kind == CertTests.ECF) "Cómo funciona" else "Cómo funciona")
            (if (kind == CertTests.ECF) listOf(
                "En el portal descargas el Excel con los casos (unos 25 comprobantes y los resúmenes de consumo).",
                "Lo subes aquí: la nube revisa cada caso con los esquemas de la DGII antes de enviar nada.",
                "Con “Enviar”, la nube firma cada caso con tu certificado y lo envía al ambiente de Certificación.",
                "Las facturas de consumo menores de RD$250 mil van como resumen; sus E32 firmados se suben en el portal.",
                "Ves cuáles fueron aceptados, cuáles siguen en proceso y cuáles fueron rechazados, con el motivo.",
            ) else listOf(
                "En el portal descargas el Excel de aprobaciones comerciales.",
                "Lo subes aquí: cada fila es una factura que aceptas o rechazas como comprador.",
                "Con “Enviar”, la nube firma cada aprobación con tu certificado y la envía a la DGII.",
            )).forEachIndexed { i, t -> Text("${i + 1}. $t", fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
            Button(onClick = { upload() }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(48.dp), shape = RoundedCornerShape(12.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                else { Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Subir el Excel del portal", fontWeight = FontWeight.Bold) }
            }
        }
        return
    }
    val stats = listOf(
        Triple("Casos", "${s.cases.size}", Color.Unspecified), Triple("Aceptados", "${s.accepted}", ex.ok),
        Triple("Esperando a la DGII", "${s.waiting}", if (s.waiting > 0) ex.warn else ex.muted),
        Triple(if (kind == CertTests.ECF) "Rechazados" else "Con error", "${s.failed}", if (s.failed > 0) ex.danger else ex.muted),
    )
    if (w.wide) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        stats.forEach { (k, v, c) -> AppCard(Modifier.weight(1f)) { Text(k, fontSize = 12.sp, color = ex.muted, maxLines = 1); Text(v, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = c) } }
    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.forEach { (k, v, c) -> AppCard(Modifier.weight(1f), padding = PaddingValues(10.dp)) { Text(k.substringBefore(" "), fontSize = 11.sp, color = ex.muted, maxLines = 1); Text(v, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = c) } }
    }
    val pending = s.cases.count { it.status == CertTests.PENDING }
    val types = s.cases.map { it.type }.distinct().sorted().joinToString(", ")
    AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.fileName, fontWeight = FontWeight.Bold)
                Text("Cargado ${Time.dateTime(s.loadedAt)} · tipos $types", fontSize = 12.sp, color = ex.muted)
            }
            if (w.wide) TextButton(onClick = { upload() }, enabled = !busy && !s.running) { Text("Cambiar archivo") }
        }
        if (s.running) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp))
            Text("La nube está enviando… ${s.cases.size - pending} de ${s.cases.size}", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
        }
        if (!w.hasCert) Text("Sube el certificado digital para poder enviar.", fontSize = 12.sp, color = ex.warn, modifier = Modifier.padding(top = 6.dp))
        FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val toSend = s.cases.count { it.status == CertTests.PENDING || it.status == CertTests.REJECTED || it.status == CertTests.ERROR }
            Button(onClick = { send("pendientes") }, enabled = w.hasCert && !busy && !s.running && toSend > 0, shape = RoundedCornerShape(12.dp)) {
                Text(if (pending == s.cases.size) "Enviar a la DGII" else "Enviar los pendientes ($toSend)")
            }
            if (s.waiting > 0) OutlinedButton(onClick = { send("consultar") }, enabled = !busy && !s.running, shape = RoundedCornerShape(12.dp)) { Text("Volver a consultar") }
            if (s.failed > 0) OutlinedButton(onClick = { send("todo") }, enabled = w.hasCert && !busy && !s.running, shape = RoundedCornerShape(12.dp)) { Text("Enviar todo de nuevo") }
            if (!w.wide) OutlinedButton(onClick = { upload() }, enabled = !busy && !s.running, shape = RoundedCornerShape(12.dp)) { Text("Cambiar archivo") }
        }
    }
    if (s.cases.isNotEmpty() && s.accepted == s.cases.size) AppCard(Modifier.fillMaxWidth(), color = ex.okSoft) {
        Text("¡Todos aceptados!", fontWeight = FontWeight.Bold, color = ex.ok)
        Text("Revisa en el portal que el paso quede completado.", fontSize = 13.sp)
    }
    if (s.cases.any { it.status == CertTests.REJECTED }) AppCard(Modifier.fillMaxWidth(), color = ex.warnSoft) {
        Text("La DGII rechazó ${s.count(CertTests.REJECTED)}", fontWeight = FontWeight.Bold, color = ex.warn)
        Text("Lee el motivo de cada uno. Si el portal reinicia el set, usa “Enviar todo de nuevo”.", fontSize = 13.sp)
    }
    val e32 = s.cases.count { it.signedE32.isNotBlank() }
    if (kind == CertTests.ECF && e32 > 0) AppCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Facturas de consumo menores de RD$250 mil", fontWeight = FontWeight.Bold)
                Text(if (e32 == 1) "Su resumen ya se envió. Sube en el portal este E32 firmado." else "Su resumen ya se envió. Sube en el portal estos $e32 E32 firmados.", fontSize = 13.sp, color = ex.muted)
            }
            OutlinedButton(onClick = {
                w.scope.launch {
                    val zip = runCatching { app.graph.cloud?.certTestE32() }.getOrNull()
                    if (zip == null) app.toast("No se pudieron traer") else files.saveAs("E32 firmados.zip", "application/zip", { it.write(zip) }) { ok -> if (ok) app.toast("Guardado") }
                }
            }, shape = RoundedCornerShape(12.dp)) { Text("Guardar (.zip)") }
        }
    }
    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        s.cases.forEachIndexed { i, c ->
            if (i > 0) HorizontalDivider(color = ex.line)
            CaseRow(w, c)
        }
    }
}

@Composable
private fun CaseRow(w: Wiz, c: CertTestCase) {
    val ex = AppTheme.extra
    val sym = w.s.currencySymbol
    val (fg, bg) = when (c.status) {
        CertTests.ACCEPTED, CertTests.CONDITIONAL -> ex.ok to ex.okSoft
        CertTests.SENT -> ex.warn to ex.warnSoft
        CertTests.PENDING -> ex.muted to MaterialTheme.colorScheme.surfaceVariant
        else -> ex.danger to ex.dangerSoft
    }
    val total = c.total.toBigDecimalOrNull()?.let { Money.format(it.movePointRight(2).toLong(), if (c.type == 46 || c.type == 47) "" else sym) } ?: c.total
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${c.n}", fontWeight = FontWeight.Bold, color = ex.muted, modifier = Modifier.width(28.dp))
            Column(Modifier.weight(1f)) {
                Text("${c.type} · ${CertTests.typeName(c.type)}" + if (c.viaRfce) " (resumen)" else "", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (w.wide) c.encf else "${c.encf} · $total", fontSize = 12.sp, color = ex.muted, fontFamily = FontFamily.Monospace)
            }
            if (w.wide) Text(total, fontSize = 14.sp, modifier = Modifier.padding(end = 12.dp))
            Pill(CertTests.label(c.status), fg, bg)
        }
        if (c.message.isNotBlank() && c.status != CertTests.ACCEPTED && !c.message.equals(CertTests.label(c.status), true)) Text(c.message.take(240), fontSize = 12.sp, color = if (c.status == CertTests.SENT) ex.muted else ex.danger,
            modifier = Modifier.padding(start = 28.dp, top = 2.dp))
    }
}

// ---------------- 6. Representación impresa ----------------

@Composable
private fun StepPrinted(w: Wiz) {
    val app = w.app
    var making by remember { mutableStateOf<EcfType?>(null) }
    StepTitle(w, "Representación impresa", "En el portal: “Simulación de representación impresa”. Subes el PDF de cada tipo que pediste y la DGII los revisa.")
    AppCard(Modifier.fillMaxWidth()) {
        CardTitle("Tus PDF de ejemplo")
        Text("Cada uno lleva el código QR de consulta, el código de seguridad y la fecha de firma, como pide la DGII. Ábrelo y guárdalo para subirlo.", fontSize = 13.sp, color = AppTheme.extra.muted)
        FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            EcfType.entries.sortedBy { it.code }.forEach { t ->
                OutlinedButton(onClick = {
                    if (making != null) return@OutlinedButton
                    making = t
                    w.scope.launch {
                        val f = runCatching { app.sampleEcfPdf(t) }.getOrNull()
                        making = null
                        if (f == null) app.toast("No se pudo hacer el PDF") else app.openPdf(f, "Ejemplo E${t.code}")
                    }
                }, shape = RoundedCornerShape(10.dp)) {
                    if (making == t) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Icon(Icons.Rounded.PictureAsPdf, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp)); Text("E${t.code} · ${t.short}", fontSize = 13.sp)
                }
            }
        }
        Text("Sube solo los tipos que pediste en tu solicitud (máximo 10 MB entre todos).", fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp))
    }
    AppCard(Modifier.fillMaxWidth()) {
        MarkRow(w, CertWizard.PRINTED, "PDF subidos y validados", "La DGII los revisa en “Validación representación impresa”", "Ya los subí")
    }
    Actions(w) { Next(w, "Seguir: URL y recepción", 7) }
}

/** PDF de ejemplo de un tipo de e-CF con los datos del negocio, para la representación impresa. */
internal suspend fun AppState.sampleEcfPdf(type: EcfType): java.io.File = sampleEcfPdf(repo, platform, settingsNow, type)

internal suspend fun sampleEcfPdf(repo: com.vitrinapos.data.Repository, platform: com.vitrinapos.platform.Platform, s: com.vitrinapos.data.AppSettings, type: EcfType): java.io.File {
    val now = Time.now()
    val emitter = repo.fiscal.emitter(s)
    val d = CertWizard.samples(emitter, s.taxRate, now).first { it.type == type }
    val t = Ecf.totals(d)
    val code = "A1B2C3"
    val issued = EcfIssued(type.code, d.encf, "", code, now, t.total, d.buyer.rnc)
    val rows = d.lines.map { DocPdf.Row(it.code, it.name, it.qty, it.price, it.amount, exempt = !it.taxable) }
    val doc = DocPdf.Doc(
        title = type.title.uppercase(), number = "e-NCF ${d.encf}", shortTitle = "e-NCF ${d.encf}",
        partyLabel = if (type == EcfType.COMPRAS) "SUPLIDOR" else "CLIENTE",
        partyName = if (type == EcfType.GASTOS_MENORES) "Gasto menor" else d.buyer.name.ifBlank { "Consumidor final" },
        partyLines = listOfNotNull(d.buyer.rnc.takeIf { it.isNotBlank() }?.let { "${if (it.length == 11) "Cédula" else "RNC"} ${TaxId.format(it)}" }),
        meta = listOf(Triple("Fecha", Time.dateTime(now), false), Triple("Forma de pago", "Efectivo", false)),
        rows = rows,
        // Los descuentos ya van en cada línea: el desglose sale igual que en el XML (exento y gravado exactos).
        amounts = DocPdf.amounts(s, d.lines.sumOf { it.amount }, 0, t.itbis, t.total, t.exempt),
        total = Money.format(t.total, s.currencySymbol),
        notesTitle = "Pago",
        notes = "Efectivo." + d.lines.sumOf { it.itbisRet }.takeIf { it > 0 }.let { r ->
            if (r == null) "" else "\nITBIS retenido: ${Money.format(r, s.currencySymbol)} · ISR retenido: ${Money.format(d.lines.sumOf { it.isrRet }, s.currencySymbol)}"
        },
        fiscal = DocPdf.Fiscal(
            qr = Ecf.qrUrl(DgiiEnv.CERT, emitter.rnc, issued, now),
            lines = listOfNotNull(
                "Código de seguridad: $code",
                "Fecha de firma: ${Ecf.stamp(now)}",
                d.sequenceExpires?.let { "Vence la secuencia: ${Ecf.day(it)}" },
                d.reference?.let { "Modifica el comprobante ${it.encf}" },
                "Consulte este comprobante en la DGII con el código QR.",
            ),
        ),
    )
    val issuerSettings = s.copy(
        taxId = s.fiscalRnc.ifBlank { s.taxId }, address = s.fiscalAddress.ifBlank { s.address },
        businessTagline = s.fiscalName.takeIf { it.isNotBlank() && it != s.businessName } ?: s.businessTagline,
    )
    return withContext(platform.io) {
        val file = java.io.File(repo.docsDir, "Ejemplo E${type.code}.pdf")
        platform.writePdf(file) { c -> DocPdf.draw(c, issuerSettings, repo.imageFile(s.logoPath), doc) }
        file
    }
}

// ---------------- 7. URL y recepción ----------------

@Composable
private fun StepUrls(w: Wiz) {
    val app = w.app
    val received by app.repo.ecfReceived.collectAsState()
    val rnc = TaxId.digits(w.s.fiscalRnc)
    StepTitle(w, "URL y recepción", "En el portal: “URL servicios prueba”, recepción de e-CF y de aprobaciones comerciales, y “URL servicios producción”.")
    Pair2(w, {
        CardTitle("Tus direcciones")
        if (w.cloud && (rnc.length == 9 || rnc.length == 11)) {
            val base = CertWizard.receptorBase(app.graph.cloudUrl, rnc)
            Text("Son las mismas para pruebas y para producción.", fontSize = 13.sp, color = AppTheme.extra.muted)
            CopyRow("Recepción", "$base/fe/recepcion/api/ecf")
            CopyRow("Aprobación comercial", "$base/fe/aprobacioncomercial/api/ecf")
            CopyRow("Autenticación", "$base/fe/autenticacion/api/semilla")
        } else Text(if (!w.cloud) "Necesitan la nube (Trabajo en red → En la nube)." else "Pon el RNC del negocio para verlas.", fontSize = 13.sp, color = AppTheme.extra.warn)
    }, {
        CardTitle("Qué pasa en estas pruebas")
        Text("1. Registras las direcciones en el portal.", fontSize = 14.sp)
        Text("2. La DGII te envía facturas de prueba: la nube las recibe y responde el acuse de recibo firmado, sola.", fontSize = 14.sp)
        Text("3. La DGII te envía aprobaciones comerciales: la nube las recibe y las anota.", fontSize = 14.sp)
        Text("4. Registras las direcciones de producción (las mismas).", fontSize = 14.sp)
        Text(if (received.isEmpty()) "Todavía no ha llegado ninguna factura." else "Tu nube ha recibido ${received.size} ${if (received.size == 1) "factura" else "facturas"}.",
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
    })
    AppCard(Modifier.fillMaxWidth()) { MarkRow(w, CertWizard.URLS, "Pruebas de recepción terminadas", "Cuando el portal lo marque como completado", "Listo") }
    Actions(w) {
        if (w.cloud) OutlinedButton(onClick = { app.open(Screen.FiscalReceived) }, shape = RoundedCornerShape(12.dp)) { Text("Ver facturas recibidas") }
        Next(w, "Seguir: declaración jurada", 8)
    }
}

// ---------------- 8. Declaración jurada ----------------

@Composable
private fun StepSworn(w: Wiz) {
    StepTitle(w, "Declaración jurada", "En el portal: genera la declaración, fírmala y súbela. La DGII revisa al representante.")
    AppCard(Modifier.fillMaxWidth()) {
        CardTitle("Cómo se hace")
        Text("1. En el portal de certificación, en “Declaración jurada”, genera el documento.", fontSize = 14.sp)
        Text("2. Fírmalo con el certificado digital y súbelo.", fontSize = 14.sp)
        Text("3. La DGII verifica que la persona del certificado esté en el RNC del negocio (“Verificación estatus”).", fontSize = 14.sp)
        Spacer(Modifier.height(6.dp))
        MarkRow(w, FiscalSteps.SWORN, "Declaración jurada firmada y subida", "", "Ya la subí")
    }
    Actions(w) { OfvButton(w); Next(w, "Seguir: producción", 9) }
}

// ---------------- 9. Producción ----------------

@Composable
private fun StepProd(w: Wiz) {
    val app = w.app
    val s = w.s
    val ranges by app.repo.fiscalRanges.collectAsState()
    var confirm by remember { mutableStateOf(false) }
    val prod = DgiiEnv.of(s.fiscalEnv) == DgiiEnv.PROD
    StepTitle(w, "Pasar a producción", "Cuando el portal diga “Finalizado”, ya eres emisor electrónico.")
    AppCard(Modifier.fillMaxWidth()) {
        MarkRow(w, FiscalSteps.AUTHORIZED, "La DGII te autorizó", "El portal muestra “Finalizado”", "Ya me autorizó")
        CheckRow(if (ranges.isNotEmpty()) CertWizard.Level.OK else null, "Secuencias e-NCF registradas",
            if (ranges.isEmpty()) "Pídelas en la OFV y regístralas aquí" else ranges.map { it.type }.distinct().joinToString(" · ") { "E$it" }, "Abrir") { app.open(Screen.FiscalSequences) }
        CheckRow(if (prod) CertWizard.Level.OK else null, "Ambiente de producción", if (prod) "Las facturas tienen validez fiscal" else "Hoy: ${DgiiEnv.of(s.fiscalEnv).title}",
            if (prod) null else "Pasar") { confirm = true }
        CheckRow(if (s.fiscalEnabled) CertWizard.Level.OK else null, "Facturar con e-CF", if (s.fiscalEnabled) "Activo" else "Se activa en Facturación electrónica", "Abrir") { app.open(Screen.Fiscal) }
    }
    if (confirm) ConfirmDialog(
        "Pasar a producción", "Úsalo solo cuando la DGII ya te autorizó y registraste las secuencias reales. Desde ahí las facturas tienen validez fiscal.", "Pasar a producción",
        onConfirm = { w.scope.launch { app.repo.updateSettings { it.copy(fiscalEnv = DgiiEnv.PROD.name) }; app.toast("Ambiente: Producción") } },
        onDismiss = { confirm = false },
    )
}
