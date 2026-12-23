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

/** Para las capturas y las pruebas: la dirección de la nube sin conectarse. */
object CatalogPreview {
    var base: String? = null
    fun reset() { base = null }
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
    val catsWithProducts = remember(categories, products) {
        val used = products.filter { OnlineCatalog.listable(it) }.mapNotNull { it.categoryId }.toSet()
        categories.filter { it.id in used }
    }
    val visibleCats = catsWithProducts.count { it.id !in c.hiddenCats }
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
                    it.copy(catalogConfig = OnlineCatalog.encode(c), bookingSlug = if (it.bookingSlug.isBlank() && c.on) Bookings.slug(slug) else it.bookingSlug)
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
            LinkButton("🔗 Copiar", "catalogo-copiar", Modifier.weight(1f)) { clipboard.setText(AnnotatedString(link)); app.toast("Enlace copiado") }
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
    fun ShowCard() = AppCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 20.dp, vertical = 14.dp)) {
        Text("Qué se muestra", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        Toggle("Precios", if (c.prices) "" else "Sale \"Pregunta el precio\"", c.prices, "catalogo-precios") { c = c.copy(prices = it) }
        HorizontalDivider(color = ex.line)
        Toggle("Productos agotados", if (c.soldOut) "Salen con \"Agotado\"" else "No salen hasta que vuelvan a tener", c.soldOut, "catalogo-agotados") { c = c.copy(soldOut = it) }
        HorizontalDivider(color = ex.line)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { picking = true }.padding(vertical = 10.dp).testTag("catalogo-categorias"),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Categorías", fontSize = 16.sp)
                Text(if (catsWithProducts.isEmpty()) "Todavía no tienes categorías con productos" else "$visibleCats de ${catsWithProducts.size} visibles", fontSize = 13.sp, color = ex.muted)
            }
            Text("Elegir ›", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
        }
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
            Toggle("Botón \"Pedir a domicilio\"", "Lleva al producto en tu página de Vitrina Pedidos", c.delivery, "catalogo-domicilio") { c = c.copy(delivery = it) }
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
                if (c.on) { ShowCard(); LookCard() }
            }
        }
    }
    if (picking) CatalogCategoriesDialog(catsWithProducts, c.hiddenCats, canEdit, { c = c.copy(hiddenCats = it) }) { picking = false }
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
