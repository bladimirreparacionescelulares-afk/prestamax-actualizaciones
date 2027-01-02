package com.vitrinapos.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.permissionDetail
import com.vitrinapos.permissionShown
import com.vitrinapos.roleDescription
import com.vitrinapos.rolesFor
import com.vitrinapos.Screen
import com.vitrinapos.data.Op
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.data.userProfileProblem
import com.vitrinapos.data.whatsappNumber
import com.vitrinapos.db.AppUser
import com.vitrinapos.platform.rememberImagePicker
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.ConfirmDialog
import androidx.compose.ui.platform.testTag
import com.vitrinapos.ui.components.Divider
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.ScreenHeader
import com.vitrinapos.ui.components.SectionTitle
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.UserAvatar
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import com.vitrinapos.ui.components.touchVerticalScroll

// ================= Usuarios (con su ficha de empleado) =================

private val WhatsGreen = Color(0xFF25D366)

/** "Cajera · Vendedor · 809-555-0101": lo que se ve de cada persona en la lista. */
private fun userLine(u: AppUser, withPhone: Boolean): String = listOf(
    u.jobTitle,
    Roles.label(u.role) + if (u.role != Roles.ADMIN && u.permissions.isNotBlank()) " (personalizado)" else "",
    if (withPhone) u.phone else "",
).filter { it.isNotBlank() }.joinToString(" · ")

private fun sinceText(ms: Long): String = Time.shortDate(ms) + " " + Time.local(ms).year

@Composable
fun UsersScreen() {
    val app = LocalAppState.current
    // Solo quien entra al programa: los empleados sin entrada están en Recursos Humanos.
    val users = app.repo.users.collectAsState().value.filter { it.usesApp == 1L }
    var creating by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Long?>(null) }
    val activeCount = users.count { it.active == 1L }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // En la computadora: la lista a la izquierda y la ficha a la derecha.
        val wide = maxWidth >= 1000.dp && users.isNotEmpty()
        Column(Modifier.fillMaxSize()) {
            ScreenHeader(
                "Usuarios",
                subtitle = "$activeCount activos" + if (wide) " · quién entra con PIN y qué puede hacer" else "",
                onBack = { app.back() },
                actions = {
                    if (wide) Button(onClick = { creating = true }, shape = RoundedCornerShape(12.dp)) {
                        Icon(Icons.Rounded.PersonAdd, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Nuevo usuario")
                    }
                },
            )
            if (wide) {
                val sel = users.firstOrNull { it.id == picked } ?: users.first()
                Row(Modifier.weight(1f).padding(horizontal = 16.dp).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(
                        Modifier.width(320.dp).fillMaxHeight().touchVerticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        AppCard(padding = PaddingValues(8.dp)) {
                            users.forEach { u -> UserRow(app, u, selected = u.id == sel.id, compact = true) { picked = u.id } }
                        }
                        if (app.user != null) OutlinedButton(onClick = { app.logout() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                            Text("Cambiar de usuario")
                        }
                        RolesHelp()
                    }
                    UserDetailBody(sel.id, Modifier.weight(1f), wide = true)
                }
            } else {
                Column(
                    Modifier.weight(1f).touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)
                        .widthIn(max = 720.dp).align(Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (users.isEmpty()) {
                        AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
                            Text("Usuarios con PIN", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Cada persona entra con su nombre y su PIN. Así queda registrado quién hizo cada venta, quién anuló o quién cambió el estado de una reparación. " +
                                    "El primer usuario será el Administrador.",
                                fontSize = 14.sp,
                            )
                        }
                    } else {
                        AppCard(padding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                            users.forEachIndexed { i, u ->
                                if (i > 0) Divider()
                                UserRow(app, u, selected = false, compact = false) { app.open(Screen.UserDetail(u.id)) }
                            }
                        }
                    }
                    Button(onClick = { creating = true }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Rounded.PersonAdd, null); Spacer(Modifier.width(8.dp)); Text(if (users.isEmpty()) "Crear el administrador" else "Nuevo usuario")
                    }
                    if (app.user != null) {
                        OutlinedButton(onClick = { app.logout() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) { Text("Cambiar de usuario") }
                    }
                    Text("Toca un usuario para ver su ficha, cambiar sus datos y lo que puede ver y hacer.", fontSize = 13.sp, color = AppTheme.extra.muted)
                    RolesHelp()
                }
            }
        }
    }
    if (creating) UserDialog(null, firstUser = users.isEmpty(), users = users, onDismiss = { creating = false })
}

@Composable
private fun RolesHelp() {
    val app = LocalAppState.current
    val s = app.settings
    SectionTitle("Qué puede hacer cada rol")
    // Solo los roles de su negocio: Técnico con el taller, Mensajero con pedidos a domicilio.
    app.rolesFor(s).forEach { r ->
        Column(Modifier.padding(vertical = 2.dp)) {
            Text(Roles.label(r), fontWeight = FontWeight.SemiBold)
            Text(app.roleDescription(r, s), color = AppTheme.extra.muted, fontSize = 13.sp)
        }
    }
}

/** Una persona en la lista: foto, nombre, puesto y rol; en el celular, su WhatsApp a un toque. */
@Composable
private fun UserRow(app: AppState, u: AppUser, selected: Boolean, compact: Boolean, onClick: () -> Unit) {
    val me = app.user?.id == u.id
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = if (compact) 8.dp else 2.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserAvatar(u.name, u.photo, 46.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(u.name + if (me) " (tú)" else "", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(userLine(u, withPhone = !compact), fontSize = 13.sp, color = AppTheme.extra.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (u.active == 0L) Pill("Inactivo", AppTheme.extra.muted, MaterialTheme.colorScheme.surfaceContainer)
        else if (!compact && u.phone.isNotBlank()) WhatsButton(app, u, small = true)
    }
}

@Composable
private fun WhatsButton(app: AppState, u: AppUser, small: Boolean) {
    val number = whatsappNumber(u.phone, app.settings.whatsappCountry) ?: return
    Row(
        Modifier.clip(RoundedCornerShape(10.dp)).background(WhatsGreen)
            .clickable { if (!app.platform.openUrl("https://wa.me/$number")) app.toast("No se pudo abrir WhatsApp") }
            .padding(horizontal = if (small) 10.dp else 12.dp, vertical = if (small) 6.dp else 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!small) { Icon(Icons.AutoMirrored.Rounded.Chat, null, Modifier.size(16.dp), tint = Color.White); Spacer(Modifier.width(6.dp)) }
        Text("WhatsApp", color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (small) 12.sp else 13.sp, lineHeight = if (small) 14.sp else 16.sp)
    }
}

/** Ficha del usuario: su foto y datos de empleado, y su acceso (PIN, sucursales, correo y permisos). */
@Composable
fun UserDetailScreen(id: Long) {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val u = users.firstOrNull { it.id == id }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(
            u?.name ?: "Usuario",
            subtitle = u?.let { listOf(it.jobTitle, Roles.label(it.role), if (it.active == 0L) "inactivo" else "").filter { s -> s.isNotBlank() }.joinToString(" · ") },
            onBack = { app.back() },
        )
        if (u == null) return@Column
        BoxWithConstraints(Modifier.weight(1f)) {
            UserDetailBody(id, Modifier.fillMaxSize(), wide = maxWidth >= 900.dp)
        }
    }
}

@Composable
private fun UserDetailBody(id: Long, modifier: Modifier, wide: Boolean) {
    val app = LocalAppState.current
    val users by app.repo.users.collectAsState()
    val u = users.firstOrNull { it.id == id } ?: return
    if (wide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProfileCard(app, u, wide = true)
            }
            Column(Modifier.weight(1f).fillMaxHeight().touchVerticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Carnet de permisos (87).
                StaffCardSection(u, wide = true)
                AccessSection(app, u, users)
            }
        }
    } else {
        Box(modifier, contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxSize().touchVerticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // Carnet de permisos (87): arriba, como en la maqueta.
                StaffCardSection(u, wide = false)
                ProfileCard(app, u, wide = false)
                AccessSection(app, u, users)
            }
        }
    }
}

private fun parseDay(t: String): Long? {
    val m = Regex("(\\d{1,2})/(\\d{1,2})/(\\d{4})").matchEntire(t.trim()) ?: return null
    val (d, mo, y) = m.destructured
    return runCatching { Time.startOfDay(kotlinx.datetime.LocalDate(y.toInt(), mo.toInt(), d.toInt())) }.getOrNull()
}

@Composable
private fun Label(text: String) {
    Text(text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.extra.muted, letterSpacing = 0.5.sp,
        modifier = Modifier.padding(top = 6.dp, start = 2.dp))
}

@Composable
private fun TwoFields(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { a(Modifier.weight(1f)); b(Modifier.weight(1f)) }
}

/** Foto, contacto y datos de empleado. Se guardan juntos con "Guardar ficha". */
@Composable
private fun ProfileCard(app: AppState, u: AppUser, wide: Boolean) {
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    var phone by remember(u.id) { mutableStateOf(u.phone) }
    var cedula by remember(u.id) { mutableStateOf(u.cedula) }
    var job by remember(u.id) { mutableStateOf(u.jobTitle) }
    var hired by remember(u.id) { mutableStateOf(if (u.hiredAt > 0) Time.date(u.hiredAt) else "") }
    var address by remember(u.id) { mutableStateOf(u.address) }
    var emName by remember(u.id) { mutableStateOf(u.emergencyName) }
    var emPhone by remember(u.id) { mutableStateOf(u.emergencyPhone) }
    var notes by remember(u.id) { mutableStateOf(u.notes) }
    var saving by remember { mutableStateOf(false) }
    var photoBusy by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val hiredAt = if (hired.isBlank()) 0L else parseDay(hired)
    fun draft(photo: String = u.photo) = Op.SetUserProfile(
        u.id, photo, phone.trim(), cedula.trim(), job.trim(), hiredAt ?: 0L, address.trim(), emName.trim(), emPhone.trim(), notes.trim(),
    )
    fun saved(photo: String) = Op.SetUserProfile(
        u.id, photo, u.phone, u.cedula, u.jobTitle, u.hiredAt, u.address, u.emergencyName, u.emergencyPhone, u.notes,
    )
    val dirty = draft() != saved(u.photo)
    val problem = if (hiredAt == null) "Escribe la fecha como día/mes/año" else userProfileProblem(draft())

    // La foto se guarda en seguida (con los demás datos como estaban guardados).
    fun setPhoto(name: String) = scope.launch {
        runCatching { app.repo.setUserProfile(saved(name)) }.onFailure { app.toast(it.message ?: "No se pudo guardar la foto") }
    }
    val picker = rememberImagePicker { temp ->
        if (temp == null) return@rememberImagePicker
        photoBusy = true
        scope.launch {
            runCatching {
                val name = app.repo.importImage(temp, "u") ?: throw IllegalStateException("No se pudo guardar la foto")
                app.repo.setUserProfile(saved(name))
            }.onFailure { app.toast(it.message ?: "No se pudo guardar la foto") }
            temp.delete()
            photoBusy = false
        }
    }

    @Composable
    fun Photo(size: Int) {
        Box {
            Box(Modifier.size(size.dp).clip(CircleShape).clickable(enabled = !photoBusy) { menu = true }) {
                UserAvatar(u.name, u.photo, size.dp, solid = true)
                if (photoBusy) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = Color.White)
                }
            }
            Box(
                Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp).size(30.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface).padding(3.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary).clickable(enabled = !photoBusy) { menu = true },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PhotoCamera, "Cambiar foto", Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onPrimary) }
            DropdownMenu(menu, { menu = false }) {
                if (picker.canTakePhoto) DropdownMenuItem(text = { Text("Tomar foto") }, onClick = { menu = false; picker.takePhoto() })
                DropdownMenuItem(text = { Text(if (picker.canTakePhoto) "Elegir de la galería" else "Elegir una foto") }, onClick = { menu = false; picker.pickFromGallery() })
                if (u.photo.isNotBlank()) DropdownMenuItem(text = { Text("Quitar la foto", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; setPhoto("") })
            }
        }
    }

    val since = if (u.hiredAt > 0) "desde el ${sinceText(u.hiredAt)}" else ""
    AppCard(padding = PaddingValues(16.dp)) {
        if (wide) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Photo(84)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(u.name, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val line = listOf(u.jobTitle.ifBlank { Roles.label(u.role) }, since).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(line, color = ex.muted, fontSize = 14.sp)
                    if (u.phone.isNotBlank()) Box(Modifier.padding(top = 2.dp)) { WhatsButton(app, u, small = false) }
                }
            }
        } else {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Photo(96)
                TextButton(onClick = { menu = true }, enabled = !photoBusy) { Text(if (u.photo.isBlank()) "Poner foto" else "Cambiar foto", fontWeight = FontWeight.SemiBold) }
                val line = listOf(u.jobTitle, since).filter { it.isNotBlank() }.joinToString(" · ")
                if (line.isNotBlank()) Text(line, color = ex.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
                if (u.phone.isNotBlank()) WhatsButton(app, u, small = false)
            }
        }
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Label("Contacto")
            TwoFields(
                { m -> TextInput(phone, { phone = it.filter { c -> c.isDigit() || c in "+-() " }.take(20) }, "Teléfono", m, keyboard = KeyboardType.Phone, placeholder = "809-555-0101") },
                { m -> TextInput(cedula, { cedula = it.filter { c -> c.isDigit() || c == '-' }.take(13) }, "Cédula", m, keyboard = KeyboardType.Number, placeholder = "001-1234567-8") },
            )
            Label("Como empleado")
            TwoFields(
                { m -> TextInput(job, { job = it.take(40) }, "Puesto", m, placeholder = com.vitrinapos.data.BusinessCopy.jobPlaceholder(app.settings)) },
                { m -> com.vitrinapos.ui.components.DatePickerField(hired, { hired = it }, "Entró el", m, title = "¿Cuándo entró a trabajar?") },
            )
            TextInput(address, { address = it.take(120) }, "Dirección")
            Label("En emergencia avisar a")
            TwoFields(
                { m -> TextInput(emName, { emName = it.take(60) }, "Nombre", m, placeholder = "Rosa Pérez (madre)") },
                { m -> TextInput(emPhone, { emPhone = it.filter { c -> c.isDigit() || c in "+-() " }.take(20) }, "Teléfono", m, keyboard = KeyboardType.Phone) },
            )
            TextInput(notes, { notes = it.take(300) }, "Notas", singleLine = false, minLines = 2)
            if (dirty && problem != null) Text(problem, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            if (dirty) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        if (saving) return@Button
                        saving = true
                        scope.launch {
                            runCatching { app.repo.setUserProfile(draft()) }
                                .onSuccess { app.toast("Ficha guardada"); cedula = com.vitrinapos.data.formatCedula(cedula) }
                                .onFailure { app.toast(it.message ?: "No se pudo guardar") }
                            saving = false
                        }
                    },
                    enabled = !saving && problem == null, shape = RoundedCornerShape(12.dp),
                ) { Text(if (saving) "Guardando…" else "Guardar ficha") }
                TextButton(onClick = {
                    phone = u.phone; cedula = u.cedula; job = u.jobTitle; hired = if (u.hiredAt > 0) Time.date(u.hiredAt) else ""
                    address = u.address; emName = u.emergencyName; emPhone = u.emergencyPhone; notes = u.notes
                }) { Text("Descartar") }
            }
        }
    }
    Text("La foto sale en la pantalla del PIN. Los datos de empleado los ve solo quien maneja Usuarios.", fontSize = 12.sp, color = ex.muted)
}

/** Acceso: nombre, rol, PIN y si está activo; sucursales, su correo y lo que puede ver y hacer. */
@Composable
private fun ColumnScope.AccessSection(app: AppState, u: AppUser, users: List<AppUser>) {
    val scope = rememberSafeScope()
    var editing by remember { mutableStateOf(false) }
    val admin = u.role == Roles.ADMIN
    val granted = Permissions.effective(u.role, u.permissions)
    val custom = !admin && u.permissions.isNotBlank()
    fun set(p: Permission, on: Boolean) = scope.launch {
        val next = if (on) granted + p else granted - p
        runCatching { app.repo.setUserPermissions(u.id, next) }.onFailure { app.toast(it.message ?: "No se pudo guardar") }
    }

    AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
        Text("Acceso", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
        @Composable
        fun AccessRow(title: String, detail: String?, action: String?, trailing: (@Composable () -> Unit)? = null) {
            Row(Modifier.fillMaxWidth().clickable { editing = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title)
                    if (detail != null) Text(detail, fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                if (action != null) Text(action, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                trailing?.invoke()
            }
        }
        AccessRow("Nombre y rol", "${u.name} · ${Roles.label(u.role)}", "Editar")
        Divider()
        AccessRow("PIN", "Para entrar en este y otros equipos. Nunca se muestra.", "Cambiar PIN")
        Divider()
        // Acceso a Vitrina (67): activo o desactivado, con "Desactivar usuario" / "Reactivar usuario".
        UserActiveSection(app, u)
        // Liquidar (prestaciones) a quien sale de la empresa; si ya se liquidó, su recibo.
        val severed by produceState<com.vitrinapos.db.Severance?>(null, u.id, u.active) { value = app.repo.severanceOf(u.id) }
        if (app.can(Permission.USERS) && (u.active == 1L || severed != null) && u.id != app.repo.currentUser.value?.id) {
            Divider()
            Row(Modifier.fillMaxWidth().clickable { app.open(com.vitrinapos.Screen.Severance(u.id)) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (severed != null) "Liquidación" else "Liquidar (sale de la empresa)")
                    Text(severed?.let { "Liquidado el ${com.vitrinapos.data.Time.date(it.paidAt)} · ver el recibo de descargo" } ?: "Prestaciones, recibo de descargo y baja",
                        fontSize = 12.sp, color = AppTheme.extra.muted)
                }
                Text(if (severed != null) "Ver" else "Liquidar", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
        }
        UserDeleteRow(app, u)
    }
    // Sucursales donde trabaja (solo si el negocio tiene más de una).
    val branchList = app.repo.branches.collectAsState().value.filter { it.active == 1L }
    if (branchList.size > 1) {
        SectionTitle("Sucursales donde trabaja")
        if (admin) Text("Los administradores trabajan en todas las sucursales.", fontSize = 13.sp, color = AppTheme.extra.muted)
        else {
            val mine = app.repo.branchesOf(u)
            AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
                branchList.forEachIndexed { i, b ->
                    if (i > 0) Divider()
                    val on = mine.isEmpty() || b.id in mine
                    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(b.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Switch(checked = on, onCheckedChange = { v ->
                            val current = if (mine.isEmpty()) branchList.map { it.id } else mine
                            val next = if (v) current + b.id else current - b.id
                            if (next.isEmpty()) { app.toast("Debe trabajar en al menos una sucursal"); return@Switch }
                            // Todas encendidas = "todas" (también las que se creen después).
                            val save = if (branchList.all { it.id in next }) emptyList() else next
                            scope.launch { runCatching { app.repo.setUserBranches(u.id, save) }.onFailure { app.toast(cloudError(it)) } }
                        })
                    }
                }
            }
            Text("En los equipos de las demás sucursales, ${u.name} no aparece en \"¿Quién va a usar la app?\".", fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
    // Pedidos a domicilio (77): lo del mensajero (lo que gana por envío, tarjeta, fiao y su ubicación).
    if (u.role == Roles.COURIER) CourierSettingsCard(u)
    // Horario, ponchado y comisión (Empleados).
    WorkSection(u)
    // Acceso con su propio correo (solo en la nube y para quien maneja los usuarios).
    if (app.graph.cloud != null) MemberAccessSection(u)
    SectionTitle("Qué puede ver y hacer")
    if (admin) {
        AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
            Text("Los administradores tienen acceso a todo.", fontWeight = FontWeight.SemiBold)
            Text(if (Roles.TECH in app.rolesFor(app.settings)) "Para limitar a esta persona, cámbiale el rol a Vendedor o Técnico y luego apaga lo que no deba usar."
                else "Para limitar a esta persona, cámbiale el rol a Vendedor y luego apaga lo que no deba usar.", fontSize = 13.sp)
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (custom) "Permisos personalizados" else "Permisos del rol ${Roles.label(u.role)}",
                fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.weight(1f),
            )
            if (custom) TextButton(onClick = { scope.launch { app.repo.setUserPermissions(u.id, null); app.toast("Permisos del rol restablecidos") } }) {
                Text("Volver a los del rol")
            }
        }
        AppCard(padding = PaddingValues(horizontal = 14.dp, vertical = 2.dp)) {
            val ms = app.settings
            // Solo los permisos de lo que el negocio ve (la regla única): un spa no ve taller, fiados, pedidos ni mensajero.
            Permission.entries.filter { p -> app.permissionShown(p, ms) }.forEachIndexed { i, p ->
                if (i > 0) Divider()
                Row(Modifier.fillMaxWidth().clickable { set(p, p !in granted) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.title, fontWeight = FontWeight.SemiBold)
                        Text(app.permissionDetail(p, ms), fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                    Switch(p in granted, { on -> set(p, on) })
                }
            }
        }
        Text("Los cambios se aplican al momento, también en los otros equipos conectados.", fontSize = 12.sp, color = AppTheme.extra.muted)
    }
    if (editing) UserDialog(u, firstUser = false, users = users, onDismiss = { editing = false })
}

/**
 * "Acceso a Vitrina": verde si entra con su PIN, gris si está desactivado; abajo "Desactivar usuario" (rojo, con su
 * confirmación) o "Reactivar usuario" (verde). Nadie se desactiva a sí mismo ni al único administrador.
 */
@Composable
private fun UserActiveSection(app: AppState, u: AppUser) {
    val scope = rememberSafeScope()
    val ex = AppTheme.extra
    val on = u.active == 1L
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val me = app.repo.currentUser.value?.id == u.id
    val users = app.repo.users.collectAsState().value
    val lastAdmin = u.role == Roles.ADMIN && users.none { it.id != u.id && com.vitrinapos.data.Hr.canEnter(it) && it.role == Roles.ADMIN }
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp)).background(if (on) ex.okSoft.copy(alpha = 0.55f) else MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, if (on) ex.ok.copy(alpha = 0.25f) else ex.line, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("usuario-acceso"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Acceso a Vitrina", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(if (on) "Puede entrar con su PIN" else "No puede entrar en ningún equipo", fontSize = 13.sp, color = ex.muted)
        }
        Pill(if (on) "Activo" else "Inactivo", if (on) ex.ok else ex.warn, if (on) ex.okSoft else ex.warnSoft)
    }
    if (!app.can(Permission.USERS)) return
    fun set(active: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { app.repo.setUserActive(u.id, active) }
                .onSuccess { app.toast(if (active) "${u.name} puede entrar otra vez" else "${u.name} ya no puede entrar") }
                .onFailure { app.toast(cloudError(it)) }
            busy = false
        }
    }
    when {
        on && me -> Text("No puedes desactivarte a ti mismo.", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
        on && lastAdmin -> Text("Es el único administrador: crea otro antes de desactivarlo.", fontSize = 12.sp, color = ex.muted, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
        on -> OutlinedButton(onClick = { confirm = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp).height(48.dp).testTag("usuario-desactivar"),
            shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ex.danger.copy(alpha = 0.45f))) {
            Text("Desactivar usuario", color = ex.danger, fontWeight = FontWeight.Bold)
        }
        else -> OutlinedButton(onClick = { set(true) }, enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp).height(48.dp).testTag("usuario-reactivar"),
            shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, ex.ok.copy(alpha = 0.45f))) {
            Text("Reactivar usuario", color = ex.ok, fontWeight = FontWeight.Bold)
        }
    }
    if (confirm) DeactivateUserDialog(u.name, onDismiss = { confirm = false }) { confirm = false; set(false) }
}

/** "¿Desactivar a Ana Martínez?" con lo que pasa (y lo que no). */
@Composable
internal fun DeactivateUserDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val ex = AppTheme.extra
    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Desactivar a $name?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("desactivar-dialogo")) {
                Text("• No podrá entrar en ningún equipo.", fontSize = 15.sp)
                Text("• Sale de las listas (vendedor, técnico, ponchador).", fontSize = 15.sp)
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    append("• Sus ventas, cierres y comisiones ")
                    pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold)); append("se quedan"); pop()
                    append(".")
                }, fontSize = 15.sp)
                Text("• Puedes reactivar su acceso cuando quieras.", fontSize = 15.sp)
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, shape = RoundedCornerShape(12.dp), modifier = Modifier.testTag("desactivar-ok"),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = ex.danger, contentColor = Color.White)) {
                Text("Desactivar", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(12.dp)) { Text("Cancelar", fontWeight = FontWeight.Bold) } },
    )
}

/** "Eliminar usuario": solo si nunca vendió, ni ponchó, ni hizo nada en Vitrina; si no, la nota de por qué no sale. */
@Composable
private fun UserDeleteRow(app: AppState, u: AppUser) {
    if (!app.can(Permission.USERS)) return
    val scope = rememberSafeScope()
    val me = app.repo.currentUser.value?.id == u.id
    val history by produceState<List<String>?>(null, u.id, u.name, u.active) { value = app.repo.userHistory(u.id) }
    var confirm by remember { mutableStateOf(false) }
    val h = history ?: return
    Divider()
    if (h.isEmpty() && !me) {
        Row(Modifier.fillMaxWidth().clickable { confirm = true }.padding(vertical = 10.dp).testTag("usuario-eliminar"), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Eliminar usuario")
                Text("Nunca hizo nada en Vitrina: se puede borrar del todo.", fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Text("Eliminar", color = AppTheme.extra.danger, fontWeight = FontWeight.SemiBold)
        }
    } else {
        Text("\"Eliminar\" solo sale si nunca vendió, ni ponchó, ni hizo nada en Vitrina." + if (h.isNotEmpty()) " ${u.name} ya tiene ${com.vitrinapos.data.Bajas.list(h)}." else "",
            fontSize = 12.5.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(vertical = 10.dp))
    }
    if (confirm) ConfirmDialog("¿Eliminar a ${u.name}?", "Nunca hizo nada en Vitrina, así que no se pierde ningún historial. Esto no se puede deshacer.", "Eliminar",
        onConfirm = {
            scope.launch {
                runCatching { app.repo.deleteUser(u.id) }.onSuccess { app.toast("Usuario eliminado"); app.back() }.onFailure { app.toast(cloudError(it)) }
            }
        }, onDismiss = { confirm = false }, destructive = true)
}
