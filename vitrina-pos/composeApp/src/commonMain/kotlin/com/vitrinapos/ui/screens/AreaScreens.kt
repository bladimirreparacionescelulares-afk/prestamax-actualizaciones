package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Checkroom
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LocalBar
import androidx.compose.material.icons.rounded.LocalPharmacy
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AreaDevice
import com.vitrinapos.data.Areas
import com.vitrinapos.data.Money
import com.vitrinapos.data.Roles
import com.vitrinapos.db.Area
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.FitText
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Áreas del negocio =================
// Un solo negocio (una cuenta, un plan y un RNC) dividido en partes, como el colmado y la ferretería del mismo local:
// cada área con sus productos, cajas, cierres, ganancias y reportes. La lógica está en el núcleo (data/Areas.kt).

/** El dibujo de cada ícono de área. */
fun areaIcon(key: String): ImageVector = when (key) {
    "cart" -> Icons.Rounded.ShoppingCart
    "tools" -> Icons.Rounded.Handyman
    "food" -> Icons.Rounded.Restaurant
    "drink" -> Icons.Rounded.LocalBar
    "clothes" -> Icons.Rounded.Checkroom
    "pharmacy" -> Icons.Rounded.LocalPharmacy
    "phone" -> Icons.Rounded.PhoneAndroid
    "home" -> Icons.Rounded.Home
    "beauty" -> Icons.Rounded.Face
    "pets" -> Icons.Rounded.Pets
    "gift" -> Icons.Rounded.CardGiftcard
    else -> Icons.Rounded.Storefront
}

/** El color del área (en oscuro, un poco más claro para que se lea). */
@Composable
fun areaColor(a: Area?): Color {
    val c = a?.let { Color(it.color) } ?: AppTheme.extra.muted
    return if (AppTheme.extra.isDark && a != null) androidx.compose.ui.graphics.lerp(c, Color.White, 0.25f) else c
}

/** El punto de color de un área (en el carrito, en las listas). */
@Composable
fun AreaDot(a: Area?, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(areaColor(a)))
}

/** El ícono del área en su cuadrito de color suave. */
@Composable
fun AreaBadge(a: Area, size: Dp = 42.dp) {
    val c = areaColor(a)
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 3.5f)).background(c.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
        Icon(areaIcon(a.icon), null, tint = c, modifier = Modifier.size(size * 0.52f))
    }
}

/** "Colmado" en su color, con fondo suave (como en la lista de equipos y empleados). [text] cambia lo que dice ("Las dos"). */
@Composable
fun AreaTag(a: Area?, text: String = a?.name ?: "Las dos", modifier: Modifier = Modifier) {
    val c = if (a == null) AppTheme.extra.muted else areaColor(a)
    Text(
        text, modifier = modifier.clip(RoundedCornerShape(8.dp)).background(if (a == null) MaterialTheme.colorScheme.surfaceContainerHigh else c.copy(alpha = 0.13f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        color = c, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1,
    )
}

/** Un chip con el punto de color: "● Colmado". El elegido va con el borde y el texto en su color. */
@Composable
fun AreaChip(a: Area?, label: String, selected: Boolean, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val c = if (a == null) MaterialTheme.colorScheme.onSurface else areaColor(a)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(
            when {
                !selected -> MaterialTheme.colorScheme.surface
                a == null -> MaterialTheme.colorScheme.surfaceContainerHighest
                else -> c.copy(alpha = 0.12f)
            },
        ).border(if (selected) 1.5.dp else 1.dp, if (selected) c else ex.line, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (a != null) { AreaDot(a); Spacer(Modifier.width(7.dp)) }
        Text(label, fontWeight = FontWeight.Bold, fontSize = 13.5.sp, color = if (selected) c else MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/**
 * El selector "Todo el negocio · Colmado · Ferretería" de Inicio, Reportes, Inventario, Gastos y Cierre de caja. Cambia el
 * área elegida para todas esas pantallas (AppState.areaFilter). Con las áreas apagadas no sale.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AreaSelector(modifier: Modifier = Modifier, allLabel: String = "Todo el negocio") {
    val app = LocalAppState.current
    val areas by app.repo.areas.collectAsState()
    val s = app.settings
    if (!app.areasOn(s)) return
    val choices = remember(areas, s, app.user) { app.areaChoices(s) }
    val sel = app.reportArea(s)
    // En el celular, si no caben, pasan a la línea de abajo (no se cortan).
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (app.seesAllAreas(s)) AreaChip(null, allLabel, sel == null) { app.areaFilter = null }
        choices.forEach { a -> AreaChip(a, a.name, sel == a.id) { app.areaFilter = a.id } }
    }
}

/** El área de un producto en la ficha: chips con el color de cada área ("Sin área" si no tiene). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProductAreaChips(selected: Long?, onSelect: (Long?) -> Unit) {
    val app = LocalAppState.current
    val areas = app.activeAreas()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Área", fontWeight = FontWeight.Bold, fontSize = 15.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            areas.forEach { a -> AreaChip(a, a.name, selected == a.id) { onSelect(a.id) } }
        }
        if (selected == null) {
            val fb = Areas.fallback(app.settings, app.repo.areas.value)?.let { id -> areas.firstOrNull { it.id == id }?.name }
            if (fb != null) Text("Sin área: se vende y se reporta en $fb (Productos sin área van a).", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}

/**
 * Este equipo entra solo a la lista de "¿Qué área usa cada equipo?" la primera vez que abre la app con las áreas
 * encendidas (con todas las áreas). No pide el permiso de Configuración: es una operación del equipo que solo lo agrega si
 * no está y nunca cambia el área de otro. Elegir su área sí lo pide.
 */
suspend fun AppState.registerAreaDevice() {
    val s = kotlinx.coroutines.withContext(Dispatchers.IO) { repo.currentSettings() }
    if (!s.areasOn || Areas.devices(s).any { it.id == repo.deviceId }) return
    if (repo.oldPrincipal.value != null) return
    runCatching { repo.registerAreaDevice(repo.localDeviceName, if (platform.isDesktop) "Computadora" else "Celular") }
}

// ---------- Configuración → Áreas del negocio ----------

@Composable
fun AreaSettingsScreen() {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val scope = rememberSafeScope()
    val all by app.repo.areas.collectAsState()
    val users by app.repo.users.collectAsState()
    val categories by app.repo.categories.collectAsState()
    val products by app.repo.products.collectAsState()
    val counts by produceState(emptyMap<Long, Int>(), all, products, s.areaDefault) { value = app.repo.productsPerArea() }
    var editing by remember { mutableStateOf<Area?>(null) }
    var adding by remember { mutableStateOf(false) }
    var device by remember { mutableStateOf<AreaDevice?>(null) }
    var employee by remember { mutableStateOf<com.vitrinapos.db.AppUser?>(null) }
    var category by remember { mutableStateOf<com.vitrinapos.db.Category?>(null) }
    fun save(change: (com.vitrinapos.data.AppSettings) -> com.vitrinapos.data.AppSettings) = scope.launch {
        runCatching { app.repo.updateSettings(change) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
    }
    fun run(block: suspend () -> Unit) = scope.launch { runCatching { block() }.onFailure { app.toast(it.message ?: "No se pudo guardar") } }
    val active = all.filter { it.active == 1L }
    val devices = Areas.devices(s).let { l -> if (l.none { it.id == app.repo.deviceId }) listOf(AreaDevice(app.repo.deviceId, app.repo.localDeviceName, if (app.platform.isDesktop) "Computadora" else "Celular")) + l else l }
    val staff = users.filter { it.active == 1L }
    fun areaById(id: Long?) = all.firstOrNull { it.id == id }
    fun listText(ids: List<Long>) = Areas.listLabel(active, ids)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Áreas del negocio", onBack = { app.back() }) {
            Switch(s.areasOn, { on ->
                if (on && active.isEmpty()) { adding = true; return@Switch }
                save { it.copy(areasOn = on) }
            }, Modifier.padding(end = 8.dp))
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 900.dp
            val main: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Un solo negocio y un solo RNC, dividido en partes con sus propias ventas, cierres y reportes.", fontSize = 13.sp, color = ex.muted)
                    active.forEach { a ->
                        val cash = devices.filter { a.id in it.areas }.map { it.name }
                        val people = staff.filter { a.id in Areas.userAreas(it) }.map { it.name.substringBefore(' ') }
                        AreaRowCard(a, listOfNotNull("${counts[a.id] ?: 0} productos", cash.joinToString(", ").takeIf { it.isNotBlank() },
                            people.joinToString(", ").takeIf { it.isNotBlank() }).joinToString(" · ")) { editing = a }
                    }
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, ex.line, RoundedCornerShape(14.dp)).clickable { adding = true }.padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("+ Agregar área", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        AreaSwitch("Nombre del área en el ticket", s.areaTicket) { v -> save { it.copy(areaTicket = v) } }
                        Divider()
                        AreaSwitch("Cada caja vende solo su área", s.areaDeviceOnly) { v -> save { it.copy(areaDeviceOnly = v) } }
                        Divider()
                        AreaSwitch("Cada empleado ve solo su área", s.areaUserOnly) { v -> save { it.copy(areaUserOnly = v) } }
                        Divider()
                        val fb = Areas.fallback(s, all)
                        AreaPickRow("Productos sin área van a", areaById(fb)?.name ?: "—", active.map { it.id to it.name }) { v -> save { it.copy(areaDefault = v) } }
                    }
                    Text("La factura electrónica sigue siendo una sola numeración: es el mismo negocio ante la DGII.", fontSize = 12.sp, color = ex.muted)
                    if (!s.areasOn && active.isNotEmpty()) Text("Apagado: todo se vende y se reporta junto, como siempre. Lo que pusiste queda guardado.",
                        fontSize = 12.sp, color = ex.warn)
                }
            }
            val side: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("¿Qué área usa cada equipo?", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        devices.forEachIndexed { i, d ->
                            if (i > 0) Divider()
                            Row(Modifier.fillMaxWidth().clickable { device = d }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(d.name + if (d.id == app.repo.deviceId) " (este equipo)" else "", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(d.kind.ifBlank { "Equipo" }, fontSize = 12.sp, color = ex.muted, maxLines = 1)
                                }
                                AreaTag(d.areas.singleOrNull()?.let(::areaById), listText(d.areas))
                            }
                        }
                    }
                    Text("Cada equipo sale aquí solo la primera vez que abre la app con las áreas encendidas (con todas). Tócalo para elegir su área.",
                        fontSize = 11.sp, color = ex.muted)
                    if (staff.isNotEmpty()) {
                        Text("Empleados", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                            staff.forEachIndexed { i, u ->
                                if (i > 0) Divider()
                                val ids = Areas.userAreas(u)
                                Row(Modifier.fillMaxWidth().clickable { employee = u }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(u.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (u.role == Roles.ADMIN && ids.isEmpty()) AreaTag(null, "Todo (administrador)")
                                    else AreaTag(ids.singleOrNull()?.let(::areaById), listText(ids))
                                }
                            }
                        }
                    }
                    if (categories.isNotEmpty()) {
                        Text("Por categoría", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                            categories.forEachIndexed { i, c ->
                                if (i > 0) Divider()
                                Row(Modifier.fillMaxWidth().clickable { category = c }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${products.count { it.categoryId == c.id }} productos", fontSize = 12.sp, color = ex.muted)
                                    }
                                    val a = areaById(c.areaId)
                                    if (a != null) AreaTag(a) else Text("Elegir ›", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        Text("Poner una categoría en un área pone en esa área todos sus productos (y los nuevos que entren a ella).", fontSize = 11.sp, color = ex.muted)
                    }
                }
            }
            Box(Modifier.fillMaxSize().touchVerticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
                if (wide) Row(Modifier.widthIn(max = 1100.dp).padding(horizontal = 16.dp).padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Box(Modifier.weight(1f)) { main() }
                    Box(Modifier.weight(1f)) { side() }
                } else Column(Modifier.widthIn(max = 640.dp).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    main(); side()
                }
            }
        }
    }

    if (adding || editing != null) AreaEditDialog(editing, all, onDismiss = { adding = false; editing = null }) { id, name, color, icon, on ->
        adding = false; editing = null
        run {
            val newId = app.repo.saveArea(id, name, color, icon, on)
            // La primera área enciende las áreas (y queda como la de "Productos sin área van a").
            if (id == null && !app.repo.currentSettings().areasOn && app.repo.areas.value.count { it.active == 1L } <= 1)
                app.repo.updateSettings { it.copy(areasOn = true, areaDefault = newId) }
            app.toast(if (id == null) "Área $name creada" else "Cambios guardados")
        }
    }
    device?.let { d ->
        AreaMultiDialog("¿Qué área usa ${d.name}?", d.name, active, d.areas, allText = "Las dos áreas (o todas)", rename = true, onDismiss = { device = null }) { name, ids ->
            device = null
            run { app.repo.setDeviceAreas(d.copy(name = name, areas = ids)); app.toast("Listo: ${name} usa ${Areas.listLabel(active, ids, "todas las áreas").lowercase()}") }
        }
    }
    employee?.let { u ->
        AreaMultiDialog("¿Qué área ve ${u.name}?", u.name, active, Areas.userAreas(u), allText = "Todas las áreas", rename = false, onDismiss = { employee = null }) { _, ids ->
            employee = null
            run { app.repo.setUserAreas(u.id, ids) }
        }
    }
    category?.let { c ->
        com.vitrinapos.ui.components.AppAlertDialog(
            onDismissRequest = { category = null },
            title = { Text("Área de ${c.name}") },
            text = {
                Column {
                    Text("Todos sus productos pasan a esa área.", fontSize = 13.sp, color = ex.muted)
                    Spacer(Modifier.height(6.dp))
                    (active.map { it.id to it.name } + (0L to "Sin área")).forEach { (id, name) ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                            category = null
                            run { val n = app.repo.setCategoryArea(c.id, id.takeIf { it > 0 }); app.toast("${c.name}: $n productos en ${if (id > 0) name else "sin área"}") }
                        }.padding(vertical = 10.dp, horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (id > 0) { AreaDot(areaById(id), 10.dp); Spacer(Modifier.width(10.dp)) }
                            Text(name, Modifier.weight(1f), fontWeight = if ((c.areaId ?: 0) == id) FontWeight.Bold else FontWeight.Normal)
                            if ((c.areaId ?: 0) == id) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            },
            confirmButton = { com.vitrinapos.ui.components.EnterTextButton(onClick = { category = null }) { Text("Cerrar") } },
        )
    }
}

/** Una tarjeta del área: el borde de su color a la izquierda, el ícono, el nombre, lo que tiene y "Editar". */
@Composable
private fun AreaRowCard(a: Area, detail: String, onEdit: () -> Unit) {
    val c = areaColor(a)
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surface)
            .border(1.dp, AppTheme.extra.line, RoundedCornerShape(14.dp)).clickable(onClick = onEdit),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(c))
        Row(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            AreaBadge(a)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(a.name, fontWeight = FontWeight.Bold, fontSize = 15.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(detail, fontSize = 12.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text("Editar", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun AreaSwitch(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!on) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Switch(on, onChange)
    }
}

@Composable
private fun AreaPickRow(title: String, value: String, options: List<Pair<Long, String>>, onPick: (Long) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        Box {
            Text("$value ▾", fontWeight = FontWeight.Bold)
            DropdownMenu(open, { open = false }) {
                options.forEach { (v, label) -> DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPick(v) }) }
            }
        }
    }
}

/** Crear o cambiar un área: nombre, color e ícono (y desactivarla). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AreaEditDialog(area: Area?, all: List<Area>, onDismiss: () -> Unit, onSave: (Long?, String, Long, String, Boolean) -> Unit) {
    var name by remember(area) { mutableStateOf(area?.name.orEmpty()) }
    val used = all.filter { it.id != area?.id }.map { it.color }.toSet()
    var color by remember(area) { mutableStateOf(area?.color ?: Areas.palette.firstOrNull { it !in used } ?: Areas.palette.first()) }
    var icon by remember(area) { mutableStateOf(area?.icon.orEmpty()) }
    var touchedIcon by remember(area) { mutableStateOf(area != null) }
    var active by remember(area) { mutableStateOf(area?.active != 0L) }
    LaunchedEffect(name) { if (!touchedIcon) icon = Areas.iconFor(name) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (area == null) "Agregar área" else "Editar ${area.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextInput(name, { name = it.take(40) }, "Nombre (Colmado, Ferretería…)")
                Text("Color", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Areas.palette.forEach { c ->
                        Box(Modifier.size(32.dp).clip(CircleShape).background(Color(c)).border(if (c == color) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .clickable { color = c }, contentAlignment = Alignment.Center) {
                            if (c == color) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Text("Ícono", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Areas.icons.forEach { k ->
                        val on = k == icon
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)).background(if (on) Color(color).copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer)
                            .border(if (on) 1.5.dp else 0.dp, if (on) Color(color) else Color.Transparent, RoundedCornerShape(11.dp))
                            .clickable { icon = k; touchedIcon = true }, contentAlignment = Alignment.Center) {
                            Icon(areaIcon(k), null, tint = if (on) Color(color) else AppTheme.extra.muted, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                if (area != null) Row(Modifier.fillMaxWidth().clickable { active = !active }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Activa")
                        Text("Desactivada no sale para elegir; sus ventas quedan en los reportes.", fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Switch(active, { active = it })
                }
            }
        },
        confirmButton = { com.vitrinapos.ui.components.EnterTextButton(enabled = name.isNotBlank(), onClick = { onSave(area?.id, name.trim(), color, icon, active) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Elegir las áreas de un equipo o de un empleado (ninguna marcada = todas). */
@Composable
private fun AreaMultiDialog(
    title: String, currentName: String, areas: List<Area>, current: List<Long>, allText: String, rename: Boolean,
    onDismiss: () -> Unit, onSave: (String, List<Long>) -> Unit,
) {
    var name by remember { mutableStateOf(currentName) }
    var picked by remember { mutableStateOf(current.filter { id -> areas.any { it.id == id } }.toSet()) }
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (rename) TextInput(name, { name = it.take(40) }, "Nombre (Caja 1, Celular de Bladimir…)")
                Row(Modifier.fillMaxWidth().clickable { picked = emptySet() }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(picked.isEmpty(), { picked = emptySet() }); Text(allText)
                }
                areas.forEach { a ->
                    val on = a.id in picked
                    Row(Modifier.fillMaxWidth().clickable { picked = if (on) picked - a.id else picked + a.id }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { picked = if (on) picked - a.id else picked + a.id })
                        AreaDot(a, 10.dp); Spacer(Modifier.width(8.dp)); Text(a.name)
                    }
                }
            }
        },
        confirmButton = {
            com.vitrinapos.ui.components.EnterTextButton(enabled = name.isNotBlank(), onClick = { onSave(name.trim(), if (picked.size == areas.size) emptyList() else picked.toList()) }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------- Inicio y Reportes: lo de cada área ----------

/**
 * "Hoy" por área (Inicio): el selector, una tarjeta por área (vendido, ganancia y %) y, en la computadora, la tabla con
 * ventas, vendido, ganancia, gastos, inventario a costo y la caja de cada área. [from]/[to]: el periodo (hoy en Inicio).
 */
@Composable
fun AreasTodayPanel(from: Long, to: Long, title: String = "Hoy", reload: Any? = null) {
    val app = LocalAppState.current
    val s = app.settings
    val ex = AppTheme.extra
    val areas by app.repo.areas.collectAsState()
    if (!app.areasOn(s)) return
    val rows by produceState<List<Areas.Row>?>(null, from, to, reload, areas) { value = app.repo.areaSummary(from, to) }
    val list = rows ?: return
    val sel = app.reportArea(s)
    val sym = s.currencySymbol
    val canProfit = app.can(com.vitrinapos.data.Permission.REPORTS)
    val shown = app.areaChoices(s).map { it.id }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 760.dp
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (wide) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 24.sp, modifier = Modifier.weight(1f))
                AreaSelector()
            } else {
                Text(title, fontWeight = FontWeight.ExtraBold, fontSize = 20.sp)
                AreaSelector()
            }
            val total = list.last()
            val cards = (if (app.seesAllAreas(s)) listOf(total) else emptyList()) + list.filter { it.areaId != null && it.areaId in shown }
            val cardOf: @Composable (Areas.Row, Modifier) -> Unit = { r, m ->
                val a = areas.firstOrNull { it.id == r.areaId }
                AreaStatCard(a, r, if (a == null) "Vendido hoy · todo" else a.name, sym, canProfit, sel == r.areaId, m) { app.areaFilter = r.areaId }
            }
            if (wide || cards.size <= 2) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { cards.forEach { cardOf(it, Modifier.weight(1f)) } }
            else {
                cardOf(cards.first(), Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { cards.drop(1).forEach { cardOf(it, Modifier.weight(1f)) } }
            }
            if (canProfit) AreaTable(list.filter { it.areaId == null || it.areaId in shown }.let { l -> if (app.seesAllAreas(s)) l else l.filter { it.areaId != null } }, areas, sym, wide)
        }
    }
}

@Composable
private fun AreaStatCard(a: Area?, r: Areas.Row, label: String, sym: String, profit: Boolean, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ex = AppTheme.extra
    val c = if (a == null) MaterialTheme.colorScheme.onSurface else areaColor(a)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surface)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) c else ex.line, RoundedCornerShape(16.dp)).clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(c))
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (a != null) { Icon(areaIcon(a.icon), null, tint = c, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(5.dp)) }
                Text(label, fontSize = 12.sp, color = ex.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            FitText(Money.format(r.sold, sym).removeSuffix(".00"), 24.sp, fontWeight = FontWeight.ExtraBold, minSize = 14.sp)
            Text(
                if (a == null) "${r.sales} ${if (r.sales == 1) "venta" else "ventas"}"
                else if (profit) "Ganancia ${Money.format(r.profit, sym).removeSuffix(".00")} · ${r.pct} %" else "${r.sales} ${if (r.sales == 1) "venta" else "ventas"}",
                fontSize = 12.sp, color = ex.muted, maxLines = 2, lineHeight = 15.sp, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** La tabla por área: ventas, vendido, ganancia, gastos, inventario a costo y la caja. En el celular, sin las dos últimas columnas. */
@Composable
fun AreaTable(rows: List<Areas.Row>, areas: List<Area>, sym: String, wide: Boolean) {
    val ex = AppTheme.extra
    fun m(v: Long) = Money.plain(v)
    AppCard(padding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)) {
        @Composable
        fun cells(first: @Composable (Modifier) -> Unit, values: List<String>, bold: Boolean, head: Boolean = false, cash: String = "") {
            Row(Modifier.fillMaxWidth().padding(vertical = if (head) 8.dp else 9.dp), verticalAlignment = Alignment.CenterVertically) {
                first(Modifier.weight(if (wide) 1.4f else 1.2f))
                values.forEachIndexed { i, v ->
                    Text(v, Modifier.weight(if (i == 0) 0.6f else 1f), textAlign = TextAlign.End, fontSize = if (head) 11.5.sp else 13.sp,
                        fontWeight = if (head || bold) FontWeight.Bold else FontWeight.Normal, color = if (head) ex.muted else MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
                if (wide) Text(cash, Modifier.weight(1.3f).padding(start = 14.dp), fontSize = if (head) 11.5.sp else 13.sp,
                    fontWeight = if (head) FontWeight.Bold else FontWeight.Normal, color = if (head) ex.muted else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val heads = if (wide) listOf("Ventas", "Vendido", "Ganancia", "Gastos", "Inventario") else listOf("Ventas", "Vendido", "Ganancia")
        cells({ md -> Text("Área", md, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = ex.muted) }, heads, bold = false, head = true, cash = "Caja")
        rows.forEach { r ->
            Divider()
            val a = areas.firstOrNull { it.id == r.areaId }
            val v = listOf(r.sales.toString(), m(r.sold), m(r.profit)) + if (wide) listOf(m(r.expenses), m(r.inventory)) else emptyList()
            cells({ md ->
                Row(md, verticalAlignment = Alignment.CenterVertically) {
                    if (a != null) { AreaDot(a); Spacer(Modifier.width(6.dp)) }
                    Text(a?.name ?: "Todo", fontWeight = if (a == null) FontWeight.Bold else FontWeight.Normal, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }, v, bold = a == null, cash = r.cash)
        }
    }
}
