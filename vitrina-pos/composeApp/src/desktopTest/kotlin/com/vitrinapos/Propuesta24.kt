package com.vitrinapos

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.use
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.KeyValue
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.theme.AppTheme
import com.vitrinapos.ui.theme.VitrinaTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test

/**
 * Maquetas (solo imágenes) de la propuesta 2.4: facturación electrónica en la nube.
 * ./gradlew :composeApp:desktopTest --tests com.vitrinapos.Propuesta24 -Dscreenshots=/carpeta
 */
class Propuesta24 {
    @OptIn(ExperimentalComposeUiApi::class)
    private fun shot(dir: File, name: String, h: Int = 900, w: Int = 412, content: @Composable () -> Unit) {
        ImageComposeScene(w * 2, h * 2, Density(2f)) {
            VitrinaTheme(dark = false) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() } }
        }.use { sc ->
            var t = 0L
            repeat(10) { sc.render(t).close(); t += 50_000_000L }
            File(dir, "$name.png").writeBytes(sc.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    /** Propuesta 2.4b: los servicios que pide la DGII y las facturas recibidas de los suplidores. */
    @Test
    fun maquetas24b() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        dir.mkdirs()
        shot(dir, "fe-b1-servicios", 1100) { ServicesMock() }
        shot(dir, "fe-b2-recibidas", 1000) { ReceivedMock() }
        shot(dir, "fe-b3-recibida-detalle", 1000) { ReceivedDetailMock() }
        shot(dir, "fe-b4-rechazar") { Dimmed({ ReceivedDetailMock() }) { RejectDialog() } }
        shot(dir, "fe-b5-respuesta-del-cliente", 1000) { SentMock() }
        val pc = 1280; val ph = 760
        shot(dir, "pc-fe-b1-recibidas", ph, pc) { Desk("Configuración") { Row { Box(Modifier.weight(1f)) { ReceivedMock() }; Box(Modifier.weight(1f)) { ReceivedDetailMock() } } } }
        shot(dir, "pc-fe-b2-servicios", ph, pc) { Desk("Configuración") { Row { Box(Modifier.weight(1f)) { ServicesMock() }; Box(Modifier.weight(1f)) { SentMock() } } } }
    }

    /** Propuesta 2.4c: la nube entrega las facturas de crédito fiscal a los clientes que son emisores electrónicos. */
    @Test
    fun maquetas24c() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        dir.mkdirs()
        shot(dir, "fe-c1-comprobantes", 1000) { DeliveryListMock() }
        shot(dir, "fe-c2-venta", 1000) { DeliverySaleMock() }
        val pc = 1280; val ph = 760
        shot(dir, "pc-fe-c1", ph, pc) { Desk("Ventas") { Row { Box(Modifier.weight(1f)) { DeliveryListMock() }; Box(Modifier.weight(1f)) { DeliverySaleMock() } } } }
    }

    @Test
    fun maquetas() {
        val dir = System.getProperty("screenshots")?.let(::File) ?: return
        dir.mkdirs()
        shot(dir, "fe-01-panel", 1000) { HubMock() }
        shot(dir, "fe-02-certificado-subir", 1000) { CertUploadMock() }
        shot(dir, "fe-03-certificado-en-la-nube", 1000) { CertCloudMock() }
        shot(dir, "fe-04-tramite-y-servicios", 1100) { DgiiMock() }
        shot(dir, "fe-05-comprobantes") { DocsMock() }
        shot(dir, "fe-06-venta-sin-internet") { OfflineSaleMock() }
        shot(dir, "fe-07-sin-copia") { Dimmed({ CartMock() }) { NoCopyDialog() } }
        shot(dir, "fe-08-pasar-a-la-nube") { MigrateMock() }

        val pc = 1280; val ph = 760
        shot(dir, "pc-fe-01-panel", ph, pc) { Desk("Configuración") { Row { Box(Modifier.weight(1f)) { HubMock() }; Box(Modifier.weight(1f)) { CertCloudMock() } } } }
        shot(dir, "pc-fe-02-tramite", ph, pc) { Desk("Configuración") { Row { Box(Modifier.weight(1f)) { DgiiMock() }; Box(Modifier.weight(1f)) { DocsMock() } } } }
        shot(dir, "pc-fe-03-sin-internet", ph, pc) { Desk("Vender") { Row { Box(Modifier.weight(1f)) { OfflineSaleMock() }; Box(Modifier.weight(1f)) { MigrateMock() } } } }
    }
}

// ---------------- piezas ----------------

@Composable
private fun Screen(title: String, sub: String? = null, content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxSize()) {
    ScreenHeader(title, subtitle = sub, onBack = {})
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}

@Composable
private fun Step(done: Boolean, title: String, detail: String, badge: String? = null, warn: Boolean = false) {
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(24.dp).clip(CircleShape).background(if (done) AppTheme.extra.ok else AppTheme.extra.line), contentAlignment = Alignment.Center) {
                if (done) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Muted(detail, 12) }
            if (badge != null) Pill(badge, if (warn) AppTheme.extra.warn else MaterialTheme.colorScheme.primary,
                if (warn) AppTheme.extra.warnSoft else MaterialTheme.colorScheme.primaryContainer)
        }
    }
}

@Composable
private fun CloudBanner(title: String, sub: String, icon: ImageVector = Icons.Rounded.CloudDone) {
    AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.Bold); Muted(sub, 12) }
        }
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, on: Boolean) {
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Muted(sub, 12) }
            Switch(on, {})
        }
    }
}

@Composable
private fun Envs(selected: Int = 0) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf("Pruebas", "Certificación", "Producción").forEachIndexed { i, t ->
            SegmentedButton(selected = i == selected, onClick = {}, shape = SegmentedButtonDefaults.itemShape(i, 3)) { Text(t, fontSize = 12.sp) }
        }
    }
}

// ---------------- pantallas ----------------

@Composable
private fun HubMock() = Screen("Facturación electrónica", "DGII · e-CF") {
    Envs()
    Muted("Pruebas: para practicar. Las facturas no tienen validez fiscal.", 12)
    CloudBanner("La nube firma y envía a la DGII", "Aunque los equipos estén apagados · última respuesta de la DGII hace 1 min")
    Step(true, "Datos del negocio", "Repuestos Sánchez SRL · 1-01-01063-2")
    Step(true, "Certificado digital", "En la nube · María Pérez · vence 15 dic 2027")
    Step(false, "Trámite con la DGII", "2 de 7 pasos marcados", badge = "En proceso", warn = true)
    Step(true, "Secuencias e-NCF", "E31 · E32 · E34 — la nube reparte bloques a cada equipo")
    Step(true, "Servicios para recibir facturas", "Listos en la nube · 3 direcciones para la DGII")
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Probar conexión con la DGII", fontWeight = FontWeight.SemiBold); Muted("La nube pide un token en pruebas con el certificado", 12) }
            OutlinedButton(onClick = {}) { Text("Probar") }
        }
    }
    AppCard(color = AppTheme.extra.okSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("Facturar con e-CF", fontWeight = FontWeight.Bold); Muted("Cada venta sale con su comprobante electrónico firmado.", 12) }
            Switch(true, {})
        }
    }
    Step(true, "Comprobantes emitidos", "128 aceptados · 2 pendientes")
}

@Composable
private fun Providers() {
    AppCard(color = AppTheme.extra.warnSoft) { Text("Lo compras tú, con tu cédula. Es un certificado de persona física para procedimientos tributarios. Dura 1 año.", fontSize = 13.sp) }
    listOf("Avansi · Viafirma" to "RD$2,360 por año (precio publicado)", "Digifirma · Cámara de Comercio de Santo Domingo" to "US$29.95 por 1 año").forEach { (n, p) ->
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(n, fontWeight = FontWeight.SemiBold); Muted(p, 12) }
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun CertUploadMock() = Screen("Certificado digital", "Para firmar las facturas") {
    SectionTitle("1. Conseguir el certificado")
    Providers()
    SectionTitle("2. Subirlo a la nube")
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.UploadFile, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Text("Archivo listo (6 KB)", fontWeight = FontWeight.SemiBold)
        }
    }
    OutlinedTextField("••••••••••", {}, label = { Text("Contraseña del certificado") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
    Big("Verificar y subir a la nube", icon = Icons.Rounded.CloudUpload)
    Muted("Se sube una sola vez para todo el negocio. La nube hace una firma de prueba y lo guarda cifrado; la contraseña no se guarda en texto. Solo el administrador puede subirlo o quitarlo.", 12)
}

@Composable
private fun CertCloudMock() = Screen("Certificado digital", "Para firmar las facturas") {
    AppCard(color = AppTheme.extra.okSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(AppTheme.extra.ok), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Check, null, tint = Color.White) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) { Text("MARÍA PÉREZ RODRÍGUEZ", fontWeight = FontWeight.Bold); Muted("Identificación 001-1234567-8 (campo SN)", 12) }
            Pill("En la nube", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
        }
    }
    AppCard {
        KeyValue("Emitido por", "Avansi S.R.L.")
        KeyValue("Válido desde", "15 dic 2026")
        KeyValue("Vence", "15 dic 2027")
        KeyValue("Subido por", "Dueño · 28 nov 2026")
    }
    SectionTitle("Sin internet")
    SwitchRow("Firmar sin internet en los equipos", "Cada equipo guarda una copia cifrada para facturar si se cae la red. La nube envía esas facturas al volver.", true)
    AppCard {
        Muted("Equipos con copia", 12)
        listOf("Caja 1 · Principal" to "Este equipo", "Celular de José · Sucursal Norte" to "Copia guardada", "Laptop oficina · Principal" to "Copia guardada").forEach { (n, st) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Devices, null, tint = AppTheme.extra.muted, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(10.dp))
                Text(n, modifier = Modifier.weight(1f), fontSize = 14.sp)
                Pill(st, AppTheme.extra.ok, AppTheme.extra.okSoft)
            }
        }
    }
    Muted("Si lo apagas, las copias se borran de los equipos y sin internet no se podrá vender con comprobante fiscal.", 12)
    TextButton(onClick = {}) { Text("Reemplazar o renovar el certificado") }
    TextButton(onClick = {}) { Text("Quitar el certificado de la nube", color = MaterialTheme.colorScheme.error) }
}

@Composable
private fun Url(label: String, url: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Muted(label, 12)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(url, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ContentCopy, "Copiar", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun DgiiMock() = Screen("Trámite con la DGII", "2 de 7 pasos") {
    Big("Abrir la Oficina Virtual de la DGII", icon = Icons.AutoMirrored.Rounded.OpenInNew)
    AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
        listOf(
            "Comprar el certificado digital" to true, "Entrar a la Oficina Virtual (OFV)" to true, "Solicitar ser emisor electrónico" to false,
            "Asignar los roles" to false, "Set de pruebas" to false, "Declaración jurada" to false, "Autorización y secuencias" to false,
        ).forEachIndexed { i, (t, d) ->
            if (i > 0) HorizontalDivider()
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(if (d) AppTheme.extra.ok else MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                    if (d) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(15.dp)) else Text("${i + 1}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp)); Text(t, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
        }
    }
    AppCard(color = AppTheme.extra.okSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudDone, null, tint = AppTheme.extra.ok); Spacer(Modifier.width(8.dp))
            Text("Servicios en internet: listos", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        }
        Muted("Copia estas direcciones en la solicitud de la OFV. La nube recibe las facturas de tus suplidores y responde a la DGII.", 12)
        Url("Autenticación", "https://api.facturaprord.online/fe/101010632/autenticacion")
        Url("Recepción de e-CF", "https://api.facturaprord.online/fe/101010632/recepcion")
        Url("Aprobación comercial", "https://api.facturaprord.online/fe/101010632/aprobacion")
    }
}

@Composable
private fun DocsMock() = Screen("Comprobantes", "Los envía la nube a la DGII") {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf("Todos", "Pendientes (2)", "Rechazados (0)").forEachIndexed { i, t ->
            FilterChip(selected = i == 0, onClick = {}, label = { Text(t, fontSize = 12.sp) })
        }
    }
    data class D(val n: String, val sub: String, val st: String, val c: Color, val bg: Color)
    val ex = AppTheme.extra
    listOf(
        D("E320000000131", "RD$ 1,770.00 · Consumo · Caja 1", "Aceptado", ex.ok, ex.okSoft),
        D("E310000000045", "RD$ 12,980.00 · Crédito fiscal · Ferretería La Esquina", "Aceptado", ex.ok, ex.okSoft),
        D("E320000000130", "RD$ 850.00 · Consumo · Celular de José", "Firmado sin internet", ex.warn, ex.warnSoft),
        D("E320000000129", "RD$ 3,400.00 · Consumo · Caja 1", "En proceso", MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer),
        D("E340000000003", "RD$ -450.00 · Nota de crédito · devolución", "Aceptado", ex.ok, ex.okSoft),
    ).forEach { d ->
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(d.n, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 14.sp); Muted(d.sub, 12) }
                Pill(d.st, d.c, d.bg)
            }
        }
    }
    Muted("“Firmado sin internet”: la nube lo envía apenas ese equipo se conecte (la DGII da 72 horas).", 12)
}

@Composable
private fun OfflineSaleMock() = Column(Modifier.fillMaxSize().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Spacer(Modifier.height(20.dp))
    Box(Modifier.size(72.dp).clip(CircleShape).background(AppTheme.extra.okSoft), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Check, null, tint = AppTheme.extra.ok, modifier = Modifier.size(40.dp))
    }
    Text("Venta cobrada", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    Text("RD$ 850.00", fontSize = 30.sp, fontWeight = FontWeight.Black)
    AppCard(color = AppTheme.extra.warnSoft) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.CloudOff, null, tint = AppTheme.extra.warn); Spacer(Modifier.width(10.dp))
            Column {
                Text("Sin internet", fontWeight = FontWeight.Bold)
                Text("Comprobante E320000000130 firmado en este equipo. La nube lo envía a la DGII cuando vuelva la red.", fontSize = 13.sp)
            }
        }
    }
    AppCard {
        KeyValue("Comprobante", "E320000000130")
        KeyValue("Código de seguridad", "Ab3xY9")
        KeyValue("Números libres en este equipo", "E32: 37 · E31: 18")
    }
    Big("Imprimir ticket", icon = Icons.Rounded.Print)
    OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp)) { Text("Nueva venta") }
}

@Composable
private fun NoCopyDialog() {
    Text("Sin internet no se puede facturar", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("Este equipo no tiene copia del certificado: el administrador no activó “Firmar sin internet”. La venta queda en el carrito; cóbrala cuando vuelva la red.", fontSize = 14.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = {}) { Text("Entendido") }
    }
}

@Composable
private fun MigrateMock() = Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Spacer(Modifier.height(10.dp))
    Text("Pasando tus datos a la nube", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    Muted("Tu negocio ya factura con e-CF: se pasa todo para seguir sin repetir números.", 14)
    listOf(
        "Ventas, inventario y clientes" to 2, "Certificado digital (cifrado)" to 2, "Secuencias e-NCF: E31, E32, E34" to 2,
        "3 comprobantes por enviar a la DGII" to 1, "Pausar el envío desde este equipo" to 0,
    ).forEach { (t, st) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(if (st == 2) AppTheme.extra.ok else MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                when (st) {
                    2 -> Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    1 -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else -> {}
                }
            }
            Spacer(Modifier.width(12.dp)); Text(t, fontWeight = if (st == 1) FontWeight.Bold else FontWeight.Normal)
        }
    }
    AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
        Text("Después de esto, la nube envía todo a la DGII y este equipo ya no lo hace por su cuenta.", fontSize = 13.sp)
    }
}

@Composable
private fun CartMock() = Screen("Vender", "Sin internet") {
    AppCard(color = AppTheme.extra.warnSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudOff, null, tint = AppTheme.extra.warn); Spacer(Modifier.width(10.dp))
            Text("Sin internet · las ventas se guardan y se envían al volver la red", fontSize = 13.sp)
        }
    }
    listOf("Cargador USB-C 20 W" to "RD$ 450.00", "Cable USB-C 1 m" to "RD$ 400.00").forEach { (n, p) ->
        AppCard { Row { Text(n, Modifier.weight(1f)); Text(p, fontWeight = FontWeight.Bold) } }
    }
    KeyValue("Total", "RD$ 850.00", strong = true)
    Big("Cobrar RD$ 850.00")
}


// ---------------- 2.4b ----------------

@Composable
private fun ServicesMock() = Screen("Servicios para la DGII", "Recibir facturas de tus suplidores") {
    CloudBanner("Activos en la nube", "Funcionan aunque los equipos estén apagados · última factura recibida hace 2 h")
    AppCard {
        Text("Dirección para la DGII", fontWeight = FontWeight.Bold)
        Muted("Cópiala en la Oficina Virtual (solicitud de emisor electrónico). Es la misma para los tres servicios.", 12)
        Url("Dirección de tu negocio", "https://api.facturaprord.online/dgii/101010632")
    }
    AppCard {
        Text("Los tres servicios", fontWeight = FontWeight.Bold)
        Url("Autenticación", "…/dgii/101010632/fe/autenticacion/api/semilla")
        Url("Recepción de e-CF", "…/dgii/101010632/fe/recepcion/api/ecf")
        Url("Aprobación comercial", "…/dgii/101010632/fe/aprobacioncomercial/api/ecf")
    }
    AppCard(color = AppTheme.extra.warnSoft) {
        Text("Qué hace cada uno", fontWeight = FontWeight.Bold)
        Text("• Recepción: un suplidor te envía su factura electrónica; la nube la revisa y le responde el acuse de recibo firmado.", fontSize = 13.sp)
        Text("• Aprobación comercial: tus clientes te dicen si aceptan o rechazan las facturas que les emites.", fontSize = 13.sp)
        Text("• Autenticación: el suplidor se identifica con su certificado antes de enviar.", fontSize = 13.sp)
    }
    Muted("Necesitan el certificado digital en la nube: con él se firman los acuses de recibo.", 12)
}

@Composable
private fun ReceivedMock() = Screen("Facturas recibidas", "De tus suplidores · e-CF") {
    Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Por responder (2)", "Aprobadas", "Rechazadas").forEachIndexed { i, t -> FilterChip(selected = i == 0, onClick = {}, label = { Text(t, fontSize = 12.sp, maxLines = 1, softWrap = false) }) }
    }
    val ex = AppTheme.extra
    data class R(val who: String, val n: String, val sub: String, val st: String, val c: Color, val bg: Color)
    listOf(
        R("TecnoImport SRL", "E310000004521", "RD$ 45,312.00 · hoy 10:42 a. m.", "Por responder", ex.warn, ex.warnSoft),
        R("Distribuidora Caribe", "E310000000877", "RD$ 12,980.00 · ayer", "Por responder", ex.warn, ex.warnSoft),
        R("Claro Dominicana", "E310000981233", "RD$ 2,950.00 · 25 nov", "Aprobada", ex.ok, ex.okSoft),
        R("Ferretería La Esquina", "E310000000301", "RD$ 1,180.00 · 22 nov", "Rechazada", ex.danger, ex.dangerSoft),
    ).forEach { r ->
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.who, fontWeight = FontWeight.Bold)
                    Text(r.n, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    Muted(r.sub, 12)
                }
                Pill(r.st, r.c, r.bg)
            }
        }
    }
    Muted("Llegan solas a la nube cuando un suplidor te factura con tu RNC. A cada una la nube ya le respondió “recibida”.", 12)
}

@Composable
private fun ReceivedDetailMock() = Screen("E310000004521", "Crédito fiscal · recibida hoy 10:42 a. m.") {
    AppCard {
        KeyValue("Suplidor", "TecnoImport SRL")
        KeyValue("RNC", "1-31-88060-0")
        KeyValue("Fecha de emisión", "28/11/2026")
        KeyValue("Subtotal", "RD$ 38,400.00")
        KeyValue("ITBIS", "RD$ 6,912.00")
        KeyValue("Total", "RD$ 45,312.00", strong = true)
    }
    AppCard {
        Muted("Detalle", 12)
        listOf("20 × Cargador USB-C 20 W" to "RD$ 9,000.00", "50 × Cable USB-C 1 m" to "RD$ 6,000.00", "30 × Mica cristal A54" to "RD$ 2,400.00", "…y 4 artículos más" to "").forEach { (a, b) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(a, Modifier.weight(1f), fontSize = 14.sp); Text(b, fontSize = 14.sp) }
        }
    }
    AppCard(color = AppTheme.extra.okSoft) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Check, null, tint = AppTheme.extra.ok); Spacer(Modifier.width(8.dp))
            Text("Acuse de recibo enviado al suplidor · firma válida", fontSize = 13.sp)
        }
    }
    Text("¿Estás de acuerdo con esta factura?", fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = {}, Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Aprobar") }
        OutlinedButton(onClick = {}, Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Rechazar", color = MaterialTheme.colorScheme.error) }
    }
    Muted("La respuesta va firmada al suplidor y con copia a la DGII. Es opcional, pero ayuda a tener tus compras en orden.", 12)
    TextButton(onClick = {}) { Text("Registrar como compra (con su NCF)") }
}

@Composable
private fun RejectDialog() {
    Text("Rechazar la factura", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("Dile al suplidor por qué. Va firmado y con copia a la DGII.", fontSize = 14.sp)
    OutlinedTextField("Los precios no coinciden con la cotización", {}, label = { Text("Motivo del rechazo") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = {}) { Text("Cancelar") }
        TextButton(onClick = {}) { Text("Rechazar", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun SentMock() = Screen("Comprobantes", "Los envía la nube a la DGII") {
    val ex = AppTheme.extra
    data class D(val n: String, val sub: String, val st: String, val c: Color, val bg: Color, val note: String)
    listOf(
        D("E310000000045", "RD$ 12,980.00 · Ferretería La Esquina", "Aceptado", ex.ok, ex.okSoft, "El cliente la aprobó · 28 nov"),
        D("E310000000044", "RD$ 3,540.00 · Taller Centro SRL", "Aceptado", ex.ok, ex.okSoft, "El cliente la rechazó: “Falta la orden de compra”"),
        D("E320000000131", "RD$ 1,770.00 · Consumo", "Aceptado", ex.ok, ex.okSoft, ""),
    ).forEach { d ->
        AppCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.n, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 14.sp); Muted(d.sub, 12)
                    if (d.note.isNotBlank()) Text(d.note, fontSize = 12.sp, color = if (d.note.contains("rechaz")) ex.danger else ex.ok)
                }
                Pill(d.st, d.c, d.bg)
            }
        }
    }
    Muted("Cuando un cliente con RNC aprueba o rechaza tu factura, su respuesta llega a la nube y sale aquí.", 12)
}


// ---------------- 2.4c ----------------

@Composable
private fun DeliveryLine(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Icon(icon, null, tint = color, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 12.sp, color = color)
    }
}

@Composable
private fun DeliveryListMock() = Screen("Comprobantes", "Los envía la nube a la DGII") {
    val ex = AppTheme.extra
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("E310000000045", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                Muted("RD$ 12,980.00 · Crédito fiscal · Ferretería La Esquina", 12)
                DeliveryLine(Icons.Rounded.MarkEmailRead, "Entregada al cliente · acuse de recibo 28 nov 3:12 p. m.", ex.ok)
                DeliveryLine(Icons.Rounded.ThumbUp, "El cliente la aprobó · 28 nov", ex.ok)
            }
            Pill("Aceptado", ex.ok, ex.okSoft)
        }
    }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("E310000000046", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                Muted("RD$ 3,540.00 · Crédito fiscal · Taller Centro SRL", 12)
                DeliveryLine(Icons.Rounded.Schedule, "Entregándose al cliente…", MaterialTheme.colorScheme.primary)
            }
            Pill("Aceptado", ex.ok, ex.okSoft)
        }
    }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("E310000000047", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                Muted("RD$ 8,260.00 · Crédito fiscal · Colmado Don Pepe", 12)
                DeliveryLine(Icons.Rounded.Info, "El cliente no es emisor electrónico: dale el ticket o el PDF", ex.muted)
            }
            Pill("Aceptado", ex.ok, ex.okSoft)
        }
    }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("E310000000048", fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                Muted("RD$ 1,180.00 · Crédito fiscal · Distribuidora Caribe", 12)
                DeliveryLine(Icons.Rounded.ErrorOutline, "No se pudo entregar: el servicio del cliente no responde", ex.danger)
            }
            Column(horizontalAlignment = Alignment.End) {
                Pill("Aceptado", ex.ok, ex.okSoft)
                TextButton(onClick = {}) { Text("Reintentar", fontSize = 12.sp) }
            }
        }
    }
    Muted("Cuando la DGII acepta una factura con RNC, la nube busca al cliente en el directorio de la DGII y, si es emisor electrónico, se la entrega. Sola, aunque los equipos estén apagados.", 12)
}

@Composable
private fun DeliverySaleMock() = Screen("Venta #0123", "28/11/2026 3:10 p. m. · María") {
    val ex = AppTheme.extra
    AppCard {
        KeyValue("Cliente", "Ferretería La Esquina SRL")
        KeyValue("RNC", "1-31-00000-0")
        KeyValue("Total", "RD$ 12,980.00", strong = true)
    }
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("E310000000045", fontWeight = FontWeight.Bold); Muted("Factura de Crédito Fiscal Electrónica", 12) }
            Pill("Aceptado", ex.ok, ex.okSoft)
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Entrega al cliente", fontWeight = FontWeight.SemiBold)
        DeliveryLine(Icons.Rounded.Check, "La DGII la aceptó · 3:11 p. m.", ex.ok)
        DeliveryLine(Icons.Rounded.MarkEmailRead, "Entregada a su servicio de recepción · 3:12 p. m.", ex.ok)
        DeliveryLine(Icons.Rounded.Verified, "Su acuse de recibo: recibida (firma válida)", ex.ok)
        DeliveryLine(Icons.Rounded.ThumbUp, "Aprobación comercial: aprobada · 28 nov", ex.ok)
    }
    Big("Reimprimir ticket", icon = Icons.Rounded.Print)
    Muted("A un cliente que no es emisor electrónico se le entrega como hoy: el ticket o el PDF.", 12)
}
