package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.Screen
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.CatalogStats
import com.vitrinapos.data.OnlineCatalog
import com.vitrinapos.data.OnlineCatalogConfig
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Shop
import com.vitrinapos.platform.PdfCanvas
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.print.Ticket
import com.vitrinapos.ui.components.AppAlertDialog
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.EnterTextButton
import com.vitrinapos.ui.components.ProductImage
import com.vitrinapos.ui.components.QrCodes
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.TouchLazyColumn
import com.vitrinapos.ui.components.TrackUnsaved
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.components.touchVerticalScroll
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ================= Catálogo en línea: Configuración → Catálogo en línea =================
// Una página bonita con los productos del negocio (…/c/<enlace>) para compartir: el enlace, el QR del mostrador, qué se
// muestra y el color. Se guarda en la configuración del negocio (catalogConfig) y llega a la nube como cualquier ajuste.

/** Para las capturas y las pruebas: la dirección de la nube y lo de "Cómo le va a tu catálogo" sin conectarse. */
object CatalogPreview {
    var base: String? = null
    var stats: CatalogStats? = null
    fun reset() { base = null; stats = null }
}

@Composable
fun CatalogOnlineScreen(wide: Boolean) {
    val app = LocalAppState.current
    val ex = AppTheme.extra
    val s = app.settings
    val scope = rememberSafeScope()
    val canEdit = app.can(Permission.SETTINGS)
    val saved = remember(s.catalogConfig) { OnlineCatalog.config(s) }
    var c by remember(s.catalogConfig) { mutableStateOf(saved) }
    var slug by remember(s.bookingSlug) { mutableStateOf(s.bookingSlug.ifBlank { Bookings.slug(s.businessName).ifBlank { "mi-negocio" } }) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var printing by remember { mutableStateOf(false) }
    var editPhone by remember { mutableStateOf(false) }
    var base by remember { mutableStateOf(CatalogPreview.base ?: app.bookingBaseUrl) }
    LaunchedEffect(Unit) { if (base.isBlank() && app.graph.cloud != null) { app.loadBookingBase(); base = app.bookingBaseUrl } }
    val inCloud = app.graph.cloud != null || CatalogPreview.base != null
    val needsSlug = s.bookingSlug.isBlank()
    val link = OnlineCatalog.link(base, s.bookingSlug)
    val live = saved.on && link.isNotBlank()
    val clipboard = LocalClipboardManager.current
    val dirty = OnlineCatalog.encode(c) != OnlineCatalog.encode(saved)
    TrackUnsaved(dirty && !busy)
    val categories by app.repo.categories.collectAsState()
    val products by app.repo.products.collectAsState()
    val areas by app.repo.areas.collectAsState()
    // Lo que puede salir: productos con precio y servicios (sin receta, controlados ni paquetes de sesiones).
    val listable = remember(products) { products.filter { OnlineCatalog.listable(it) || OnlineCatalog.serviceListable(it) } }
    val catsWithProducts = remember(categories, listable) {
        val used = listable.mapNotNull { it.categoryId }.toSet()
        categories.filter { it.id in used }
    }
    val visibleCats = catsWithProducts.count { it.id !in c.hiddenCats }
    val activeAreas = remember(areas) { areas.filter { it.active == 1L } }
    val showAreas = s.areasOn && activeAreas.isNotEmpty()
    val serviceCount = remember(listable, c) {
        val catAreas = categories.associate { it.id to it.areaId }
        listable.count { OnlineCatalog.serviceShown(it, c.copy(services = true), OnlineCatalog.areaOf(it, catAreas, s)) }
    }
    // Los escondidos a mano: las variantes de un mismo producto cuentan como uno.
    val hiddenCount = remember(listable, c.hiddenProducts) {
        val off = c.hiddenProducts.toSet()
        listable.filter { it.id in off }.distinctBy { if (it.variantGroup.isBlank()) "p${it.id}" else "g${it.variantGroup}" }.size
    }
    var pickingAreas by remember { mutableStateOf(false) }
    var pickingProducts by remember { mutableStateOf(false) }
    // "Cómo le va a tu catálogo": lo pide a la nube al abrir (sin internet, una nota corta; nunca traba la pantalla).
    var stats by remember { mutableStateOf(CatalogPreview.stats) }
    var statsFailed by remember { mutableStateOf(false) }
    LaunchedEffect(saved.on) {
        if (!saved.on || CatalogPreview.stats != null) return@LaunchedEffect
        val cloud = app.graph.cloud ?: run { statsFailed = true; return@LaunchedEffect }
        stats = runCatching { cloud.catalogStats() }.getOrNull()
        statsFailed = stats == null
    }
    val shopOn = remember(s.shopConfig) { Shop.config(s).on }
    val phone = c.whatsappPhone.ifBlank { s.phone }
    val problem = when {
        c.on && needsSlug && Bookings.slug(slug).length < 3 -> "El enlace debe tener por lo menos 3 letras o números"
        c.on && c.whatsapp && OnlineCatalog.whatsapp(c, s) == null -> "Escribe el número de WhatsApp del botón (o apaga el botón)"
        else -> null
    }
    val coverPicker = rememberImagePicker { temp ->
        if (temp != null) scope.launch {
            val name = runCatching { app.repo.importImage(temp, "portada") }.onFailure { app.toast(cloudError(it)) }.getOrNull()
            temp.delete()
            if (name != null) c = c.copy(cover = name) else app.toast("No se pudo usar esa foto. Prueba con otra.")
        }
    }

    fun save() {
        if (busy) return
        problem?.let { app.toast(it); return }
        busy = true
        scope.launch {
            runCatching {
                app.repo.updateSettings {
                    it.copy(catalogConfig = OnlineCatalog.encode(c)).copy(bookingSlug = if (it.bookingSlug.isBlank() && c.on) Bookings.slug(slug) else it.bookingSlug)
                }
            }.onSuccess { app.unsaved = null; app.toast(if (c.on) "Listo: tu catálogo está en internet" else "Cambios guardados") }
                .onFailure { app.toast(cloudError(it)) }
            busy = false
        }
    }

    @Composable
    fun Toggle(title: String, sub: String, checked: Boolean, tag: String, bold: Boolean = false, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = canEdit) { onChange(!checked) }.padding(vertical = 8.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, fontSize = if (bold) 17.sp else 16.sp)
                if (sub.isNotBlank()) Text(sub, fontSize = 13.sp, color = ex.muted)
            }
            Spacer(Modifier.width(10.dp))
            Switch(checked, onChange, enabled = canEdit)
        }
    }

    @Composable
    fun LinkButton(text: String, tag: String, modifier: Modifier, enabled: Boolean = live, onClick: () -> Unit) =
        OutlinedButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxHeight().heightIn(min = 48.dp).testTag(tag),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
            Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = TextAlign.Center)
        }

    @Composable
    fun OnCard() = AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        Toggle("Mostrar mi catálogo en internet", "Una página bonita con tus productos, para compartir", c.on, "catalogo-encendido", bold = true) { c = c.copy(on = it) }
        if (!c.on) return@AppCard
        HorizontalDivider(color = ex.line, modifier = Modifier.padding(vertical = 6.dp))
        if (needsSlug) {
            TextInput(slug, { slug = it.lowercase().replace(' ', '-').filter { ch -> ch.isLetterOrDigit() || ch == '-' }.take(40) }, "Tu enlace (…/c/)",
                Modifier.fillMaxWidth().testTag("catalogo-enlace"), hint = "Solo letras, números y guiones (sin acentos). Es el mismo de Vitrina Pedidos y las reservas.")
        } else Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.5.dp, ex.line, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text("Tu enlace", fontSize = 12.sp, color = ex.muted)
            Text(link.ifBlank { "…/c/${s.bookingSlug}" }, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("catalogo-link"))
        }
        if (!live) Text(if (needsSlug) "Toca Guardar y tu enlace queda listo para compartir." else "Toca Guardar para encender tu página.",
            fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LinkButton("🔗 Copiar", "catalogo-copiar", Modifier.weight(1f)) { clipboard.setText(AnnotatedString(link)); app.toastCopied("Enlace copiado") }
            LinkButton("💬 Compartir", "catalogo-compartir", Modifier.weight(1f)) {
                app.platform.shareText("Mira nuestro catálogo: $link", "Catálogo de ${s.businessName}")
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LinkButton("▦ Imprimir QR para el mostrador", "catalogo-qr", Modifier.weight(1f)) { printing = true }
            LinkButton("👁 Ver como cliente", "catalogo-ver", Modifier.weight(1f)) { if (!app.platform.openUrl(link)) app.toast("Abre $link en el navegador") }
        }
    }

    @Composable
    fun Pick(title: String, sub: String, tag: String, onClick: () -> Unit) =
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onClick() }.padding(vertical = 10.dp).testTag(tag),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp)
                Text(sub, fontSize = 13.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(10.dp))
            Text("Elegir ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }

    @Composable
    fun ShowCard() = AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        Text("Qué se muestra", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        // Cada negocio muestra solo lo suyo: sus áreas, sus categorías y los productos que el dueño deja.
        if (showAreas) {
            Pick("Áreas", OnlineCatalog.areasText(activeAreas.map { it.name to (it.id !in c.hiddenAreas) }), "catalogo-areas") { pickingAreas = true }
            HorizontalDivider(color = ex.line)
        }
        Pick("Categorías", if (catsWithProducts.isEmpty()) "Todavía no tienes categorías con productos" else "$visibleCats de ${catsWithProducts.size} visibles",
            "catalogo-categorias") { picking = true }
        HorizontalDivider(color = ex.line)
        Pick("Productos", if (hiddenCount == 0) "Todos" else "Todos menos $hiddenCount que escondiste", "catalogo-productos") { pickingProducts = true }
        HorizontalDivider(color = ex.line)
        Toggle("Servicios", when {
            !c.services -> "No salen"
            serviceCount == 0 -> "No tienes servicios con precio"
            else -> "Tus servicios con su precio ($serviceCount)"
        }, c.services, "catalogo-servicios") { c = c.copy(services = it) }
        HorizontalDivider(color = ex.line)
        Toggle("Precios", if (c.prices) "" else "Sale \"Pregunta el precio\"", c.prices, "catalogo-precios") { c = c.copy(prices = it) }
        HorizontalDivider(color = ex.line)
        Toggle("Productos agotados", if (c.soldOut) "Salen con \"Agotado\"" else "No salen hasta que vuelvan a tener", c.soldOut, "catalogo-agotados") { c = c.copy(soldOut = it) }
        HorizontalDivider(color = ex.line)
        Toggle("Ofertas de la semana", "Tus promociones activas, arriba", c.offers, "catalogo-ofertas") { c = c.copy(offers = it) }
        HorizontalDivider(color = ex.line)
        Toggle("Botón de WhatsApp", phone.ifBlank { "Falta el número" }, c.whatsapp, "catalogo-whatsapp") { c = c.copy(whatsapp = it) }
        if (c.whatsapp) {
            if (editPhone || phone.isBlank()) TextInput(c.whatsappPhone, { c = c.copy(whatsappPhone = it.take(20)) }, "Número de WhatsApp del botón",
                Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("catalogo-whatsapp-numero"), placeholder = s.phone.ifBlank { "809-555-0100" },
                hint = if (s.phone.isNotBlank()) "Vacío: el teléfono del negocio (${s.phone})" else null)
            else Text("Cambiar número", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = canEdit) { editPhone = true }.padding(bottom = 8.dp).testTag("catalogo-cambiar-numero"))
        }
        if (shopOn) {
            HorizontalDivider(color = ex.line)
            Toggle("Botón \"Pedir este\"", "Abre el producto en tu página de Vitrina Pedidos", c.delivery, "catalogo-domicilio") { c = c.copy(delivery = it) }
        }
        if (wide) Text("\"Áreas\" solo aparece si tu negocio tiene áreas. Los productos sin precio, los de receta y los controlados nunca salen.",
            fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 10.dp))
    }

    @Composable
    fun StatsCard() = AppCard(Modifier.fillMaxWidth().testTag("catalogo-estadisticas"), padding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)) {
        Text("Cómo le va a tu catálogo", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        val st = stats
        if (st == null) {
            Text(if (statsFailed) "Se ve con internet" else "Buscando…", fontSize = 13.sp, color = ex.muted)
            return@AppCard
        }
        Text("Últimos ${st.days} días", fontSize = 13.sp, color = ex.muted)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((ico, n, label) in listOf(Triple("👀", st.visits, "visitas"), Triple("💬", st.whatsapp, "toques a WhatsApp"), Triple("🛒", st.orders, "fueron a pedir"))) {
                Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.background).padding(12.dp)) {
                    Text(ico, fontSize = 18.sp)
                    Text(n.toString(), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    Text(label, fontSize = 12.sp, color = ex.muted, lineHeight = 15.sp)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Lo más visto", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        if (st.top.isEmpty()) Text("Todavía nadie ha abierto un producto.", fontSize = 13.sp, color = ex.muted, modifier = Modifier.padding(top = 4.dp))
        st.top.forEach { t ->
            HorizontalDivider(color = ex.line, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t.icon, fontSize = 16.sp)
                Spacer(Modifier.width(10.dp))
                Text(t.name, Modifier.weight(1f), fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.n.toString(), fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }

    @Composable
    fun LookCard() = AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        Text("Apariencia", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OnlineCatalog.COLORS.forEach { sw ->
                val on = c.color == sw.key
                Box(Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).border(3.dp, if (on) Color(0xFFF0B400) else Color.Transparent, RoundedCornerShape(15.dp))
                    .clickable(enabled = canEdit) { c = c.copy(color = sw.key) }.padding(4.dp).testTag("catalogo-color-${sw.key}")) {
                    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(11.dp)).background(Color(sw.main)))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (c.cover.isNotBlank()) {
                ProductImage(c.cover, "Portada", Modifier.size(width = 72.dp, height = 46.dp), RoundedCornerShape(10.dp))
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Foto de portada", fontSize = 16.sp)
                Text("Opcional · si no, un fondo con tu color", fontSize = 13.sp, color = ex.muted)
            }
            if (c.cover.isNotBlank()) TextButton(onClick = { c = c.copy(cover = "") }, enabled = canEdit) { Text("Quitar") }
            TextButton(onClick = { coverPicker.pickFromGallery() }, enabled = canEdit, modifier = Modifier.testTag("catalogo-portada")) {
                Text(if (c.cover.isBlank()) "Subir ›" else "Cambiar ›", fontWeight = FontWeight.Bold)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Catálogo en línea", subtitle = "Configuración · Vender en internet", onBack = if (app.stack.isNotEmpty()) ({ app.back() }) else null) {
            if (canEdit && inCloud) Button(onClick = { save() }, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.testTag("catalogo-guardar")) {
                Text(if (busy) "Guardando…" else "Guardar", fontWeight = FontWeight.Bold)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 820.dp).fillMaxWidth().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (!inCloud) {
                    AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(20.dp)) {
                        Text("🛍️ Tu catálogo en internet", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Spacer(Modifier.height(6.dp))
                        Text("El catálogo en línea es una página con tus productos, precios y fotos para compartir por WhatsApp o con un QR en el mostrador. " +
                            "Necesita la nube: tu página vive en internet. Para tenerla, este negocio tiene que trabajar en la nube de Vitrina POS.",
                            fontSize = 14.sp, color = ex.muted)
                        if (app.allows(Screen.Network)) TextButton(onClick = { app.open(Screen.Network) }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                            Text("Ver Equipos y nube ›", fontWeight = FontWeight.Bold)
                        }
                    }
                    return@Column
                }
                if (!canEdit) Text("Solo quien tiene permiso de Configuración cambia estos ajustes.", fontSize = 13.sp, color = ex.muted)
                if (dirty && problem != null) Text(problem, color = ex.danger, fontSize = 14.sp)
                OnCard()
                if (c.on) { if (saved.on) StatsCard(); ShowCard(); LookCard() }
            }
        }
    }
    if (picking) CatalogCategoriesDialog(catsWithProducts, c.hiddenCats, canEdit, { c = c.copy(hiddenCats = it) }) { picking = false }
    if (pickingAreas) CatalogAreasDialog(activeAreas, c.hiddenAreas, canEdit, { c = c.copy(hiddenAreas = it) }) { pickingAreas = false }
    if (pickingProducts) {
        val catAreas = remember(categories) { categories.associate { it.id to it.areaId } }
        CatalogProductsDialog(listable, categories, c.hiddenProducts, canEdit, s.currencySymbol, { p ->
            when {
                p.categoryId != null && p.categoryId in c.hiddenCats -> "No sale: escondiste su categoría"
                OnlineCatalog.areaOf(p, catAreas, s)?.let { it in c.hiddenAreas } == true -> "No sale: escondiste su área"
                OnlineCatalog.serviceListable(p) && !c.services -> "No sale: los servicios están apagados"
                else -> null
            }
        }, { c = c.copy(hiddenProducts = it) }) { pickingProducts = false }
    }
    if (printing) AppAlertDialog(
        onDismissRequest = { printing = false },
        title = { Text("Imprimir el QR del catálogo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Ponlo en el mostrador o en la puerta: el cliente lo escanea con la cámara y ve tus productos.", fontSize = 14.sp, color = ex.muted)
                OutlinedButton(onClick = {
                    printing = false
                    app.print(catalogPoster(app.settingsNow, link)) { app.toast("Elige la impresora de tickets en Configuración → Impresora y ticket") }
                }, Modifier.fillMaxWidth().testTag("catalogo-qr-ticket"), shape = RoundedCornerShape(12.dp)) { Text("🧾 En la impresora de tickets", fontWeight = FontWeight.Bold) }
                OutlinedButton(onClick = {
                    printing = false
                    scope.launch {
                        val f = runCatching { catalogPosterPdf(app, link) }.getOrNull()
                        if (f != null) app.open(Screen.PdfViewer(f.path, "QR del catálogo")) else app.toast("No se pudo hacer el PDF")
                    }
                }, Modifier.fillMaxWidth().testTag("catalogo-qr-pdf"), shape = RoundedCornerShape(12.dp)) { Text("📄 Hoja grande (PDF)", fontWeight = FontWeight.Bold) }
            }
        },
        confirmButton = { TextButton(onClick = { printing = false }) { Text("Cerrar") } },
    )
}

/** Elegir las categorías que salen en el catálogo (las nuevas salen solas). */
@Composable
private fun CatalogCategoriesDialog(cats: List<com.vitrinapos.db.Category>, hidden: List<Long>, canEdit: Boolean, onChange: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    var off by remember { mutableStateOf(hidden.toSet()) }
    AppAlertDialog(
        onDismissRequest = { onChange(off.toList()); onDismiss() },
        modifier = Modifier.widthIn(max = 520.dp),
        title = { Text("Categorías que se ven") },
        text = {
            Column {
                Text("Las que desmarques no salen en tu catálogo. Las categorías nuevas salen solas.", fontSize = 13.sp, color = AppTheme.extra.muted)
                Spacer(Modifier.height(6.dp))
                if (cats.isEmpty()) Text("Todavía no tienes categorías con productos. Se ven todos tus productos.", color = AppTheme.extra.muted)
                TouchLazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(cats.size) { i ->
                        val cat = cats[i]
                        val on = cat.id !in off
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = canEdit) { off = if (on) off + cat.id else off - cat.id }
                            .padding(vertical = 2.dp).testTag("catalogo-cat-${cat.id}"), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on, null)
                            Text(cat.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { EnterTextButton(onClick = { onChange(off.toList()); onDismiss() }) { Text("Listo") } },
    )
}

/** Elegir las áreas del negocio que salen (solo si tiene áreas). Un producto sin área siempre sale. */
@Composable
private fun CatalogAreasDialog(areas: List<com.vitrinapos.db.Area>, hidden: List<Long>, canEdit: Boolean, onChange: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    var off by remember { mutableStateOf(hidden.toSet()) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 520.dp),
        title = { Text("Áreas que se ven") },
        text = {
            Column {
                Text("Los productos de las áreas que desmarques no salen en tu catálogo. Los que no tienen área salen siempre.", fontSize = 13.sp, color = AppTheme.extra.muted)
                Spacer(Modifier.height(6.dp))
                areas.forEach { a ->
                    val on = a.id !in off
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = canEdit) { off = if (on) off + a.id else off - a.id }
                        .padding(vertical = 2.dp).testTag("catalogo-area-${a.id}"), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null)
                        Text(listOf(a.icon, a.name).filter { it.isNotBlank() }.joinToString(" "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        confirmButton = { EnterTextButton(onClick = { onChange(off.filter { id -> areas.any { it.id == id } }); onDismiss() }) { Text("Listo") } },
    )
}

/** Una fila de "Productos que se ven": un producto (o todas sus variantes juntas). */
private class PickRow(val ids: List<Long>, val name: String, val variants: String, val price: String, val cat: Long?, val key: String, val blocked: String?)
/** El título de un grupo (su categoría) con las filas que tiene. */
private class PickGroup(val key: String, val title: String, val rows: List<PickRow>)

/**
 * Elegir uno por uno los productos que se ven: buscador sin acentos, Todos / Escondidos, por categoría con "Marcar todos",
 * las variantes en una sola fila. Los productos nuevos salen solos. Lista perezosa: un catálogo de miles no se traba.
 */
@Composable
private fun CatalogProductsDialog(products: List<com.vitrinapos.db.Product>, categories: List<com.vitrinapos.db.Category>, hidden: List<Long>, canEdit: Boolean,
                                  symbol: String, blocked: (com.vitrinapos.db.Product) -> String?, onChange: (List<Long>) -> Unit, onDismiss: () -> Unit) {
    val ex = AppTheme.extra
    var off by remember { mutableStateOf(hidden.toSet()) }
    var q by remember { mutableStateOf("") }
    var onlyHidden by remember { mutableStateOf(false) }
    // Los escondidos al tocar "Escondidos": la lista no cambia mientras se marcan (si no, se irían de la vista).
    var hiddenView by remember { mutableStateOf(emptySet<Long>()) }
    val groups = remember(products, categories) {
        val names = categories.associate { it.id to it.name }
        val rows = products.groupBy { if (it.variantGroup.isBlank()) "p${it.id}" else "g${it.variantGroup}" }.values.map { g ->
            val first = g.first()
            val price = if (OnlineCatalog.serviceListable(first)) OnlineCatalog.servicePrice(first).let { (k, v) ->
                when (k) { OnlineCatalog.SvcPrice.ASK -> "Consultar"; OnlineCatalog.SvcPrice.FROM -> "Desde " + com.vitrinapos.data.Money.whole(v, symbol); else -> com.vitrinapos.data.Money.whole(v, symbol) }
            } else com.vitrinapos.data.Money.whole(g.minOf { it.price }, symbol)
            val variants = if (g.size > 1) "${g.size} opciones · " + g.joinToString(", ") { it.variantName.ifBlank { it.name } }.take(60) else ""
            val name = if (g.size > 1) first.name else listOf(first.name, first.variantName).filter { it.isNotBlank() }.joinToString(" ")
            PickRow(g.map { it.id }, name, variants, price, first.categoryId?.takeIf { it in names }, OnlineCatalog.norm(name + " " + first.variantName), blocked(first))
        }
        val byCat = rows.groupBy { it.cat }
        byCat.keys.filterNotNull().sortedBy { OnlineCatalog.norm(names[it].orEmpty()) }.map { id -> PickGroup("c$id", names[id].orEmpty(), byCat[id]!!.sortedBy { it.key }) } +
            listOfNotNull(byCat[null]?.let { PickGroup("sin", "Sin categoría", it.sortedBy { r -> r.key }) })
    }
    val words = OnlineCatalog.norm(q).split(' ').filter { it.isNotEmpty() }
    val shown = remember(groups, q, onlyHidden, hiddenView) {
        groups.map { g -> PickGroup(g.key, g.title, g.rows.filter { r -> words.all { it in r.key } && (!onlyHidden || r.ids.any { it in hiddenView }) }) }.filter { it.rows.isNotEmpty() }
    }
    val hiddenRows = remember(groups, off) { groups.sumOf { g -> g.rows.count { r -> r.ids.any { it in off } } } }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 640.dp),
        title = { Text("Productos que se ven") },
        text = {
            Column {
                Text("Desmarca los que no quieres en tu catálogo. Los productos nuevos salen solos.", fontSize = 13.sp, color = ex.muted)
                Spacer(Modifier.height(10.dp))
                TextInput(q, { q = it }, "Buscar producto", Modifier.fillMaxWidth().testTag("catalogo-productos-buscar"), placeholder = "🔎 Nombre del producto")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    @Composable fun Chip(text: String, on: Boolean, tag: String, onClick: () -> Unit) =
                        Box(Modifier.clip(RoundedCornerShape(50)).background(if (on) ex.ink else Color.Transparent).border(1.dp, if (on) ex.ink else ex.line, RoundedCornerShape(50))
                            .clickable { onClick() }.padding(horizontal = 14.dp, vertical = 7.dp).testTag(tag)) {
                            Text(text, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = if (on) MaterialTheme.colorScheme.surface else ex.ink)
                        }
                    Chip("Todos", !onlyHidden, "catalogo-productos-todos") { onlyHidden = false }
                    Chip("Escondidos ($hiddenRows)", onlyHidden, "catalogo-productos-escondidos") { hiddenView = off; onlyHidden = true }
                }
                Spacer(Modifier.height(6.dp))
                if (shown.isEmpty()) Text(if (onlyHidden) "No escondiste ninguno: se ven todos." else if (q.isNotBlank()) "No encontramos \"${q.trim()}\"." else "Todavía no tienes productos con precio.",
                    color = ex.muted, fontSize = 14.sp, modifier = Modifier.padding(vertical = 16.dp))
                TouchLazyColumn(Modifier.heightIn(max = 440.dp)) {
                    shown.forEach { g ->
                        item(key = "h" + g.key) {
                            val all = g.rows.all { r -> r.ids.none { it in off } }
                            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(g.title.uppercase(), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 13.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (canEdit) Text(if (all) "Desmarcar todos" else "Marcar todos", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                        val ids = g.rows.flatMap { it.ids }
                                        off = if (all) off + ids else off - ids.toSet()
                                    }.padding(horizontal = 4.dp, vertical = 4.dp).testTag("catalogo-marcar-${g.key}"))
                            }
                            HorizontalDivider(color = ex.line)
                        }
                        items(g.rows.size, key = { i -> "r" + g.key + ":" + g.rows[i].ids.first() }) { i ->
                            val r = g.rows[i]
                            val on = r.ids.none { it in off }
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(enabled = canEdit) { off = if (on) off + r.ids else off - r.ids.toSet() }
                                .padding(vertical = 4.dp).testTag("catalogo-prod-${r.ids.first()}"), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(on, null)
                                Column(Modifier.weight(1f)) {
                                    Text(r.name, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 19.sp)
                                    val sub = when { !on -> "Escondido"; r.blocked != null -> r.blocked; r.variants.isNotEmpty() -> r.variants; g.key == "sin" && groups.size > 1 -> "Sale en \"Otros\""; else -> "" }
                                    if (sub.isNotEmpty()) Text(sub, fontSize = 12.5.sp, color = ex.muted, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(r.price, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
        confirmButton = {
            EnterTextButton(onClick = {
                // Solo los que existen (un producto borrado se olvida) y con el tope del ajuste.
                val all = products.map { it.id }.toSet()
                onChange(off.filter { it in all }.take(OnlineCatalog.MAX_HIDDEN)); onDismiss()
            }, modifier = Modifier.testTag("catalogo-productos-listo")) { Text("Listo") }
        },
    )
}

/** El cartel del mostrador en la impresora de tickets: el nombre, "Mira nuestro catálogo", el QR y el enlace. */
fun catalogPoster(s: AppSettings, link: String): Ticket {
    val t = Ticket.of(s)
    t.center(s.businessName.ifBlank { "Mi Tienda" }, Ticket.Style.Bold)
    t.rule()
    t.center("MIRA NUESTRO CATÁLOGO", Ticket.Style.Bold)
    t.center("Productos y precios en tu celular")
    t.blank()
    t.qr(link)
    t.blank()
    t.center("Escanea el código con la cámara")
    t.center("y pregúntanos por WhatsApp.")
    t.blank()
    t.center(link.removePrefix("https://"))
    return t
}

/** El mismo cartel en una hoja carta (PDF): para imprimir grande y pegarlo en la puerta o la vitrina. */
suspend fun catalogPosterPdf(app: com.vitrinapos.AppState, link: String): File = withContext(app.platform.io) {
    val s = app.settingsNow
    val file = File(app.repo.docsDir, "QR del catálogo.pdf")
    val w = 612f; val h = 792f
    val sw = OnlineCatalog.swatch(OnlineCatalog.config(s).color)
    app.platform.writePdf(file, w, h) { c: PdfCanvas ->
        c.rect(0f, 0f, w, 150f, sw.main)
        c.text(w / 2, 82f, s.businessName.ifBlank { "Mi Tienda" }.take(40), 30f, bold = true, color = 0xFFFFFFFF, align = PdfCanvas.TextAlign.Center)
        if (s.businessTagline.isNotBlank()) c.text(w / 2, 112f, s.businessTagline.take(70), 13f, color = 0xFFE8F2EF, align = PdfCanvas.TextAlign.Center)
        c.text(w / 2, 214f, "Mira nuestro catálogo", 34f, bold = true, align = PdfCanvas.TextAlign.Center)
        c.text(w / 2, 244f, "Escanea el código con la cámara de tu celular", 15f, color = 0xFF56606A, align = PdfCanvas.TextAlign.Center)
        val q = 300f
        val qx = (w - q) / 2; val qy = 280f
        c.rect(qx - 14f, qy - 14f, q + 28f, q + 28f, 0xFFF2F1EC, 18f)
        val m = QrCodes.matrix(link)
        val cell = q / m.width
        for (yy in 0 until m.height) for (xx in 0 until m.width) if (m[xx, yy]) c.rect(qx + xx * cell, qy + yy * cell, cell + 0.2f, cell + 0.2f, 0xFF111111)
        c.text(w / 2, qy + q + 52f, link.removePrefix("https://"), 15f, bold = true, color = sw.main, align = PdfCanvas.TextAlign.Center)
        c.text(w / 2, qy + q + 80f, "Pregúntanos por WhatsApp" + (s.phone.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""), 13f, color = 0xFF56606A,
            align = PdfCanvas.TextAlign.Center)
    }
    file
}
