package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Percent
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Scale
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Feature
import com.vitrinapos.offers
import com.vitrinapos.sees
import com.vitrinapos.waTemplates
import com.vitrinapos.data.Time
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Avatar
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.theme.AppTheme

// ================= Configuración en lista (1.70) =================

internal val SETTINGS_GROUPS = listOf("Negocio y ventas", "Equipos de este negocio", "Seguridad y datos", "Mensajes")

/** El orden en que salen los grupos en el celular (Mensajes, después de Negocio y ventas). */
internal val SETTINGS_GROUPS_SHOWN = listOf(SETTINGS_GROUPS[0], SETTINGS_GROUPS[3], SETTINGS_GROUPS[1], SETTINGS_GROUPS[2])

/** Partes que se editan con el borrador y el botón "Guardar". */
internal val SAVE_KEYS = setOf("negocio", "impuestos", "impresora", "ventas", "seguridad", "modulos", "catalogo")

/**
 * Una fila de Configuración. [target]: otra pantalla (Usuarios, Etiquetadora…); sin él, una parte de esta.
 * [words]: palabras para el buscador ("itbis", "gaveta"…).
 */
/** Las opciones de la báscula en Configuración. */
private val SCALE_KEYS = setOf("bascula-caja", "bascula")

internal class SettingsEntry(
    val key: String, val icon: ImageVector, val tint: Color, val title: String, val hint: String, val group: String,
    val words: String, val target: Screen? = null, val adminOnly: Boolean = true,
    val subtitle: (AppState) -> String,
) {
    fun visible(app: AppState, admin: Boolean): Boolean = (!adminOnly || admin) && (target == null || app.allows(target)) &&
        (key != "plan" || app.graph.cloud != null) && (key != "seguros" || app.insuranceOn()) &&
        // La báscula, solo en los negocios que pesan o que ya la usan (ver AppState.scaleShown).
        (key !in SCALE_KEYS || app.scaleShown())
    fun matches(q: String): Boolean {
        val n = norm(q)
        return n.isBlank() || norm("$title $hint $words").contains(n)
    }
}

private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").trim()

/** Las palabras del buscador de cada módulo (solo las de lo que se le ofrece al negocio). */
private val MODULE_WORDS: Map<Feature, String> = linkedMapOf(
    Feature.TALLER to "taller garantia diagnostico", Feature.IMEI to "imei", Feature.VARIANTS to "variantes", Feature.CARWASH to "lavadero",
    Feature.SPA to "masajes spa", Feature.DELIVERY to "domicilio delivery mensajero", Feature.ENVASES to "envases cascos",
    Feature.PROMOS to "promociones 3x2 combo", Feature.RECIPES to "recetas produccion", Feature.LOYALTY to "puntos", Feature.FIADOS to "fiados cuotas",
)

/** WhatsApp automático: lo que sale solo en este negocio (las plantillas que le aplican). */
private fun waHint(app: AppState?): String {
    val t = app?.waTemplates() ?: return "Recordatorios y recibos que salen solos por tu WhatsApp Business"
    val parts = listOfNotNull("recordatorios de citas".takeIf { t.any { it.feature == Feature.SPA } }, "aviso de equipo listo".takeIf { t.any { it.feature == Feature.TALLER } },
        "recordatorios y recibos de cuotas".takeIf { t.any { it.feature == Feature.FIADOS } })
    if (parts.isEmpty()) return "Avisos que salen solos por tu WhatsApp Business"
    return (if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " y " + parts.last()).replaceFirstChar { it.uppercase() } + " que salen solos por tu WhatsApp Business"
}

private fun waWords(app: AppState?): String {
    val t = app?.waTemplates() ?: return "recibo cuota fiado taller listo"
    return listOfNotNull("cita agendada".takeIf { t.any { it.feature == Feature.SPA } }, "taller listo".takeIf { t.any { it.feature == Feature.TALLER } },
        "recibo cuota fiado".takeIf { t.any { it.feature == Feature.FIADOS } }).joinToString(" ")
}

/**
 * [quotes]: el módulo de cotizaciones está encendido (sin él, la parte se llama solo "Ventas"). [app]: para que los ejemplos y las
 * palabras del buscador sean las de su negocio (la regla única: un spa que busca "taller" no encuentra Módulos por esa palabra).
 */
internal fun settingsEntries(quotes: Boolean = true, app: AppState? = null): List<SettingsEntry> = listOf(
    SettingsEntry("negocio", Icons.Rounded.Store, Color(0xFFEF6C00), "Negocio", "Nombre, logo, RNC y dirección", SETTINGS_GROUPS[0],
        "logo nombre rnc direccion telefono eslogan vendedor") { a -> a.settingsNow.let { s -> s.taxId.takeIf { it.isNotBlank() }?.let { "RNC $it" } ?: s.businessName } },
    SettingsEntry("impuestos", Icons.Rounded.Percent, Color(0xFF2E7D32), "Impuestos y moneda", "El impuesto y la moneda de los precios", SETTINGS_GROUPS[0],
        "itbis impuesto moneda precio incluye tasa") { s -> s.settingsNow.let { "${it.taxName} ${it.taxRate.toString().removeSuffix(".0")} % · ${it.currencySymbol}" } },
    if (quotes) SettingsEntry("ventas", Icons.Rounded.ShoppingCart, Color(0xFF1565C0), "Ventas y cotizaciones", "Reglas de venta y validez de las cotizaciones", SETTINGS_GROUPS[0],
        "descuento caja abierta existencias stock cotizacion condiciones validez temporada navidad diseño adorno") { "Reglas de venta, descuentos, validez" }
    else SettingsEntry("ventas", Icons.Rounded.ShoppingCart, Color(0xFF1565C0), "Ventas", "Reglas de venta y descuentos", SETTINGS_GROUPS[0],
        "descuento caja abierta existencias stock temporada navidad diseño adorno") { "Reglas de venta y descuentos" },
    SettingsEntry("caja-pedidos", Icons.Rounded.ShoppingCart, Color(0xFF0E7C66), "Cobrar en caja", "Vendedor y cajero separados: pedidos que cobra la caja", SETTINGS_GROUPS[0],
        "pedido vendedor cajero caja despacho apartar vence papelito", target = Screen.OrderSettings) { app ->
        app.settingsNow.let { s -> if (s.ordersOn) "Encendido · vence en ${com.vitrinapos.data.Orders.expiryLabel(s.orderExpiry).lowercase()}" else "Apagado: cada equipo vende y cobra" }
    },
    // Puntos para clientes (74): ganan al comprar y pagan con ellos.
    SettingsEntry("puntos", Icons.Rounded.Star, Color(0xFFF2A900), "Puntos para clientes", "Los clientes ganan puntos al comprar y pagan con ellos", SETTINGS_GROUPS[0],
        "puntos lealtad fidelidad cliente frecuente canjear premio recompensa vencen dobles", target = Screen.LoyaltySettings) { app ->
        com.vitrinapos.data.Loyalty.of(app.settingsNow).let { c ->
            if (c.on) "Encendido · 1 punto por cada ${com.vitrinapos.data.Money.whole(c.perAmount, app.settingsNow.currencySymbol)}" else "Apagado"
        }
    },
    // Venta al por mayor (85): precios más bajos para quien compra en cantidad.
    SettingsEntry("mayor", Icons.Rounded.Sell, Color(0xFF1E5BB8), "Venta al por mayor", "Precios más bajos para quien compra en cantidad", SETTINGS_GROUPS[0],
        "por mayor mayorista al por mayor precio cantidad colmado distribuidor revendedor cliente por mayor lista de precios", target = Screen.WholesaleSettings) { app ->
        app.settingsNow.let { s -> if (s.wholesaleOn) "Encendido · precio normal menos ${s.wholesalePct} %" else "Apagado" }
    },
    SettingsEntry("areas", Icons.Rounded.Storefront, Color(0xFFE0612F), "Áreas del negocio", "Un solo RNC dividido en partes: " + (app?.let { com.vitrinapos.data.BusinessCopy.areasExample(it.settingsNow) } ?: "colmado, ferretería…"), SETTINGS_GROUPS[0],
        "area areas colmado ferreteria seccion parte division departamento local", target = Screen.AreaSettings) { app ->
        app.settingsNow.let { s -> if (s.areasOn) app.activeAreas().joinToString(" · ") { it.name }.ifBlank { "Encendido" } else "Apagado: todo junto" }
    },
    SettingsEntry("catalogo", Icons.Rounded.QrCode2, Color(0xFF0E7C66), "Productos y catálogo", "Catálogo Vitrina: códigos de barras compartidos", SETTINGS_GROUPS[0],
        "catalogo vitrina compartir codigo de barras escanear crear productos foto") { app ->
        if (app.settingsNow.shareCatalog) "Compartes tus productos nuevos (sin precios)" else "No compartes tus productos"
    },
    // Catálogo en línea: la página …/c/<enlace> con los productos (Vender en internet).
    SettingsEntry("catalogo-linea", Icons.Rounded.Storefront, Color(0xFF11796A), "Catálogo en línea", "Una página bonita con tus productos, para compartir", SETTINGS_GROUPS[0],
        "catalogo en linea pagina web internet vitrina compartir whatsapp qr mostrador productos precios vender en internet", target = Screen.CatalogSettings) { app ->
        com.vitrinapos.data.OnlineCatalog.config(app.settingsNow).let { c -> if (c.on) "Encendido" + (app.settingsNow.bookingSlug.takeIf { it.isNotBlank() }?.let { " · …/c/$it" } ?: "") else "Apagado" }
    },
    SettingsEntry("modulos", Icons.Rounded.Extension, Color(0xFF6A1B9A), "Módulos", "Lo que se muestra según tu tipo de negocio", SETTINGS_GROUPS[0],
        "etiquetas tipo de negocio " + MODULE_WORDS.filter { (f, _) -> app?.offers(f) ?: true }.values.joinToString(" ")) { app ->
        // Lo que ve (la regla única), no los interruptores: uno que quedó encendido de otro tipo no se nombra.
        listOfNotNull("Taller".takeIf { app.sees(Feature.TALLER) }, "IMEI".takeIf { app.sees(Feature.IMEI) }, "Variantes".takeIf { app.sees(Feature.VARIANTS) },
            "Lavadero".takeIf { app.sees(Feature.CARWASH) }, "Masajes".takeIf { app.sees(Feature.SPA) }, "Cotizaciones".takeIf { app.sees(Feature.QUOTES) },
            "A domicilio".takeIf { app.sees(Feature.DELIVERY) }, "Envases".takeIf { app.sees(Feature.ENVASES) }, "Promociones".takeIf { app.sees(Feature.PROMOS) },
            "Recetas".takeIf { app.sees(Feature.RECIPES) }).joinToString(", ").ifBlank { "Ninguno extra" }
    },
    // WhatsApp automático (Meta WhatsApp Cloud API): los avisos salen solos por el número de WhatsApp Business del negocio.
    SettingsEntry("whatsapp", Icons.Rounded.Forum, Color(0xFF1FA45B), "WhatsApp automático", waHint(app), SETTINGS_GROUPS[3],
        "whatsapp automatico meta business api mensajes recordatorio plantilla aviso " + waWords(app), target = Screen.WhatsAppSettings) { app ->
        app.repo.waConf.value.let { p ->
            when {
                p.on && p.check.isNotBlank() -> "Revisar la conexión"
                p.on -> "Conectado" + (p.number.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                else -> "Sin conectar: \"Recordar\" abre WhatsApp"
            }
        }
    },
    SettingsEntry("seguros", Icons.Rounded.HealthAndSafety, Color(0xFF1E63C6), "Seguros (ARS)", "Las ARS con las que trabaja tu farmacia", SETTINGS_GROUPS[0],
        "ars seguro farmacia senasa humano universal palic cobertura autorizacion reclamacion") { app ->
        app.repo.insurers.value.count { it.active == 1L }.let { if (it == 0) "Sin ARS" else "$it ${if (it == 1) "ARS activa" else "ARS activas"}" }
    },
    SettingsEntry("impresora", Icons.Rounded.Print, Color(0xFF455A64), "Impresora y ticket", "La impresora de tickets de este equipo y cómo sale el ticket", SETTINGS_GROUPS[1],
        "impresora ticket papel 58 80 bluetooth gaveta logo acentos codigo de barras mensaje", adminOnly = false) { app ->
        app.settingsNow.let { if (it.printerName.isNotBlank()) "${it.paperWidthMm} mm · ${it.printerName}" else "Sin impresora elegida" }
    },
    SettingsEntry("etiquetadora", Icons.Rounded.QrCode2, Color(0xFF00838F), "Etiquetadora", "", SETTINGS_GROUPS[1],
        "etiquetas impresora de etiquetas tspl zpl", target = Screen.LabelPrinter, adminOnly = false) { app ->
        app.settingsNow.let { if (it.labelPrinterId.isNotBlank()) "${it.labelPrinter.language.title} · ${it.labelPrinterName}" else "Sin configurar" }
    },
    SettingsEntry("bascula-caja", Icons.Rounded.Scale, Color(0xFF0F2A3F), "Báscula de esta caja", "", SETTINGS_GROUPS[1],
        "bascula peso libra kilo balanza usb serie com bluetooth red teclado torrey toledo cas dibal digi mettler tara", target = Screen.ScaleDevice, adminOnly = false) { app ->
        app.settingsNow.let { s -> if (s.liveScaleOn) "Conectada · " + app.liveScale.describe(s) else "Sin báscula conectada" }
    },
    // Modo ponchador (60): una tableta (o este equipo) donde los empleados marcan la entrada y la salida.
    SettingsEntry("ponchador", Icons.Rounded.Badge, Color(0xFF0B5E4E), "Ponchador", "Una tableta en la entrada para marcar con PIN o carnet, con foto", SETTINGS_GROUPS[1],
        "ponchador ponchar reloj marcar entrada salida asistencia kiosco tableta carnet foto huella empleados", target = Screen.PonchadorSettings, adminOnly = false) { app ->
        val s = app.settingsNow
        val all = com.vitrinapos.data.Ponchador.stations(s.ponchadores)
        all[app.repo.deviceId]?.let { "Este equipo: $it" } ?: if (all.isEmpty()) "Apagado" else "${all.size} ${if (all.size == 1) "ponchador" else "ponchadores"}: ${all.values.joinToString(", ")}"
    },
    SettingsEntry("bascula", Icons.Rounded.Scale, Color(0xFFF9A825), "Etiquetas de báscula", "", SETTINGS_GROUPS[1],
        "bascula peso libra kilo etiqueta balanza codigo de barras", target = Screen.ScaleLabels, adminOnly = false) { app ->
        app.settingsNow.let { s ->
            listOfNotNull("Conectada a la caja".takeIf { s.liveScaleOn }, "Lee etiquetas".takeIf { s.scaleOn }).joinToString(" · ").ifBlank { "Productos por peso" }
        }
    },
    SettingsEntry("nube", Icons.Rounded.Cloud, Color(0xFF1E88E5), "Equipos y nube", "", SETTINGS_GROUPS[1],
        "nube red equipos cuenta trabajo en red sincronizar correo contraseña", target = Screen.Network) { app ->
        when {
            app.graph.cloud != null || app.graph.inCloud -> "En la nube"
            app.graph.client != null -> "Conectado a un equipo principal"
            else -> "Este equipo trabaja solo"
        }
    },
    SettingsEntry("usuarios", Icons.Rounded.Badge, Color(0xFFD81B60), "Usuarios y PIN", "", SETTINGS_GROUPS[2],
        "usuarios pin permisos empleados cajero", target = Screen.Users) { app ->
        app.repo.users.value.count { it.active == 1L }.let { if (it == 0) "Sin usuarios" else "$it ${if (it == 1) "activo" else "activos"}" }
    },
    // Carnet de permisos (87): el encargado autoriza pasando su carnet por el lector o con Mi carnet.
    SettingsEntry("carnets", Icons.Rounded.Badge, Color(0xFF0E7C66), "Carnet de permisos", "El encargado autoriza con su carnet o Mi carnet", SETTINGS_GROUPS[2],
        "carnet permisos autorizar encargado qr codigo de barras lector escaner mi carnet pin gaveta anular devolver", target = Screen.StaffCardSettings) { app ->
        app.settingsNow.let { s -> if (s.staffCardOn) com.vitrinapos.data.StaffCards.active(app.repo.users.value).size.let { n -> "Encendido · $n ${if (n == 1) "carnet activo" else "carnets activos"}" } else "Apagado: se autoriza con el PIN" }
    },
    SettingsEntry("seguridad", Icons.Rounded.Lock, Color(0xFF8E24AA), "Seguridad", "Bloqueo, cierre de caja y autorizaciones", SETTINGS_GROUPS[2],
        "bloquear pin cierre a ciegas diferencia devolucion merma autorizacion") { "Bloqueo, cierre de caja y autorizaciones" },
    SettingsEntry("datos", Icons.Rounded.Shield, Color(0xFF2E7D32), "Datos y respaldo", "Dónde están guardados tus datos", SETTINGS_GROUPS[2],
        "respaldo copia restaurar datos nube backup ejemplo") { app ->
        when {
            app.graph.cloud != null || app.graph.inCloud -> "Guardados en la nube"
            app.graph.client != null -> "Los guarda el equipo principal"
            app.settingsNow.lastBackupAt > 0 -> "Último respaldo: ${Time.shortDate(app.settingsNow.lastBackupAt)}"
            else -> "Solo en este equipo · sin respaldo"
        }
    },
    SettingsEntry("actualizaciones", Icons.Rounded.SystemUpdate, Color(0xFF546E7A), "Actualizaciones", "La versión de Vitrina POS de este equipo", SETTINGS_GROUPS[2],
        "version actualizar nueva", adminOnly = false) { app ->
        "Vitrina POS ${com.vitrinapos.AppInfo.VERSION}" + if (app.update != null) " · hay una nueva" else ""
    },
    SettingsEntry("plan", Icons.Rounded.WorkspacePremium, Color(0xFF0B5E4E), "Mi plan", "", SETTINGS_GROUPS[2],
        "plan pagar prueba suscripcion precio", target = Screen.MyPlan) { app ->
        app.graph.cloud?.plan?.value?.let { "${it.planName} · ${planStateText(it)}" } ?: ""
    },
)

@Composable
internal fun SettingsSearch(q: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = AppTheme.extra.muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (q.isEmpty()) Text("Buscar un ajuste (ITBIS, impresora, PIN…)", color = AppTheme.extra.muted, fontSize = 14.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(q, onChange, singleLine = true, textStyle = TextStyle(fontSize = 14.5.sp, color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.fillMaxWidth())
        }
        if (q.isNotEmpty()) Text("✕", color = AppTheme.extra.muted, modifier = Modifier.clickable { onChange("") }.padding(start = 8.dp))
    }
}

@Composable
private fun EntryIcon(e: SettingsEntry, box: Int = 38) {
    Box(Modifier.size(box.dp).clip(RoundedCornerShape(11.dp)).background(e.tint.copy(alpha = if (AppTheme.extra.isDark) 0.22f else 0.13f)), contentAlignment = Alignment.Center) {
        Icon(e.icon, null, tint = e.tint, modifier = Modifier.size((box * 0.55).dp))
    }
}

/** Las filas de un grupo, dentro de una tarjeta con separadores. */
@Composable
internal fun SettingsList(rows: List<SettingsEntry>, onClick: (SettingsEntry) -> Unit) {
    val app = LocalAppState.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface).border(1.dp, AppTheme.extra.line, RoundedCornerShape(18.dp))) {
        rows.forEachIndexed { i, e ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(AppTheme.extra.line))
            SettingsMenuRow(e, e.subtitle(app), selected = false, compact = false) { onClick(e) }
        }
    }
}

/** Ícono a la izquierda, nombre y lo que tiene puesto, y la flecha. */
@Composable
internal fun SettingsMenuRow(e: SettingsEntry, sub: String, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    // 1.87: lo que el plan no trae (áreas, cobrar en caja, báscula, ponchador) sale con candado y en qué plan viene.
    val lock = e.target?.let { LocalAppState.current.planLock(it) }
    val sub = if (lock != null) planAvailText(lock) else sub
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(if (compact) 12.dp else 0.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = if (compact) 10.dp else 14.dp, vertical = if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        EntryIcon(e, if (compact) 32 else 38)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.title, fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold, fontSize = if (compact) 14.sp else 15.sp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            if (sub.isNotBlank()) Text(sub, fontSize = 12.3.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (lock != null) { Spacer(Modifier.width(6.dp)); PlanLockIcon() }
        if (!compact) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = AppTheme.extra.muted)
    }
}

/** Logo, nombre y RNC del negocio, con "Editar". */
@Composable
internal fun SettingsBusinessCard(onEdit: () -> Unit) {
    val s = LocalAppState.current.settings
    AppCard(onClick = onEdit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (s.logoPath != null) ProductImage(s.logoPath, s.businessName, Modifier.size(48.dp), RoundedCornerShape(14.dp))
            else Avatar(s.businessName, 48.dp, square = true)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.businessName, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(s.taxId.takeIf { it.isNotBlank() }?.let { "RNC $it" }, s.phone.takeIf { it.isNotBlank() }).filterNotNull().joinToString(" · ")
                    .ifBlank { "Toca para completar los datos del negocio" }, fontSize = 12.5.sp, color = AppTheme.extra.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("Editar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
    }
}

/** "Mi plan · Plan Pro · quedan 9 días" con "Ver plan" (solo en la nube). */
@Composable
internal fun SettingsPlanCard() {
    val app = LocalAppState.current
    val cloud = app.graph.cloud ?: return
    if (!app.allows(Screen.MyPlan)) return
    val p = cloud.plan.collectAsState().value ?: return
    val left = daysLeft(p.until)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, Color(0xFF14806A))))
            .clickable { app.open(Screen.MyPlan) }.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Mi plan", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
            Text("Plan ${p.planName}" + if (p.state == "TRIAL") " · prueba gratis" else "", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Text(when (p.state) { "TRIAL", "ACTIVE" -> if (left == 1) "Queda 1 día" else "Quedan $left días"; else -> planStateText(p) },
                color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
        }
        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.cta).padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text("Ver plan", color = AppTheme.extra.onCta, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
        }
    }
}

/**
 * Datos y respaldo (1.70): en la nube los datos ya están guardados (la copia es opcional y no se restaura aquí, para no
 * mezclarla con la nube); en un equipo solo, el aviso y los respaldos; conectado a un principal, lo hace el principal.
 */
@Composable
internal fun DataAndBackup(saved: AppSettings, onBackup: () -> Unit, onRestore: () -> Unit, onSamples: () -> Unit, cloudPreview: Boolean = false) {
    val app = LocalAppState.current
    val graph = app.graph
    val ex = AppTheme.extra
    val last = if (saved.lastBackupAt > 0) Time.dateTime(saved.lastBackupAt) else "nunca"
    when {
        graph.client != null -> AppCard {
            Text("Los datos los guarda el equipo principal", fontWeight = FontWeight.Bold)
            Text("Este equipo está conectado a un principal: los respaldos se hacen en el equipo principal, que guarda los datos de todos.", color = ex.muted, fontSize = 13.sp)
        }
        cloudPreview || graph.cloud != null || graph.inCloud -> {
            val st = graph.cloud?.status?.collectAsState()?.value
            val pending by app.repo.pendingSales.collectAsState()
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ex.okSoft).padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).clip(RoundedCornerShape(23.dp)).background(ex.ok), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Cloud, null, tint = Color.White)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Tus datos están guardados en la nube", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Se guardan solos con cada venta y cambio.", fontSize = 12.5.sp, color = ex.muted)
                    }
                }
                Spacer(Modifier.height(8.dp))
                InfoRow("Última vez que se guardó", st?.lastSync?.takeIf { it > 0 }?.let { Time.dateTime(it) } ?: "Esperando conexión")
                InfoRow("Pendientes por enviar", if (pending == 0L) "0" else "$pending · se envían al volver el internet")
                InfoRow("Si se daña o pierdes este equipo", "Entras con tu cuenta y está todo")
            }
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Copia en tu poder", fontWeight = FontWeight.Bold)
                    Text("  (opcional)", fontSize = 12.5.sp, color = ex.muted)
                }
                Text("Descarga una copia cifrada para guardarla en una memoria USB o en Drive, por ejemplo para tu contador o por tranquilidad.",
                    fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(vertical = 6.dp))
                OutlinedButton(onClick = onBackup, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) { Text("⬇ Descargar copia de seguridad") }
                Text("Última copia: $last", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp))
            }
        }
        else -> {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ex.warnSoft).padding(16.dp)) {
                Text("⚠ Tus datos están solo en este equipo", fontWeight = FontWeight.Bold, color = ex.warn, fontSize = 15.5.sp)
                Text("Si se daña, se pierde o lo roban, se pierden las ventas y el inventario. Haz un respaldo seguido y guárdalo fuera (USB, correo, Drive).",
                    fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                Text("Último respaldo: $last", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 10.dp)) {
                    Button(onClick = onBackup, Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Crear respaldo") }
                    OutlinedButton(onClick = onRestore, Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text("Restaurar") }
                }
            }
            if (app.allows(Screen.Network)) AppCard(onClick = { app.open(Screen.Network) }) {
                Text("☁ Mejor: guárdalo en la nube", fontWeight = FontWeight.Bold)
                Text("Con una cuenta de Vitrina tus datos se guardan solos y los ves en varios equipos.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
                Text("Pasar a la nube ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
    // Los ejemplos solo se cargan en un negocio sin productos (si no, se repetirían categorías y proveedores).
    val catalog by app.repo.products.collectAsState()
    if (catalog.isEmpty()) TextButton(onClick = onSamples) { Text("Cargar productos de ejemplo") }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Text(label, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}
