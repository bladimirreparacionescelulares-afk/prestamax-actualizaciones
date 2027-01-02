package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.net.BranchInfo
import com.vitrinapos.net.BusinessChoice
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.vitrinapos.ui.components.touchVerticalScroll

/** Botón "Cambiar de negocio" (2.6): solo en equipos que trabajan con la cuenta en la nube. */
@Composable
fun SwitchBusinessButton(modifier: Modifier = Modifier.fillMaxWidth(), outlined: Boolean = true) {
    val app = LocalAppState.current
    if (!app.graph.inCloud || app.graph.memberUserId != null) return
    if (outlined) OutlinedButton(onClick = { app.askSwitchBusiness = true }, modifier = modifier.height(50.dp), shape = RoundedCornerShape(14.dp)) {
        Icon(Icons.Rounded.SwapHoriz, null); Spacer(Modifier.width(8.dp)); Text("Cambiar de negocio", fontWeight = FontWeight.SemiBold)
    } else TextButton(onClick = { app.askSwitchBusiness = true }, modifier = modifier) {
        Icon(Icons.Rounded.SwapHoriz, null); Spacer(Modifier.width(8.dp)); Text("Cambiar de negocio")
    }
}

/**
 * "Cambiar de negocio": con la misma cuenta, sin escribir el correo otra vez. Se pide la contraseña, se elige el negocio
 * (y la sucursal, si tiene varias) y el equipo envía lo pendiente, cierra la sesión de este negocio y entra en el otro.
 */
@Composable
fun SwitchBusinessDialog() {
    val app = LocalAppState.current
    if (!app.askSwitchBusiness) return
    val graph = app.graph
    val scope = rememberSafeScope()
    val email = graph.cloudEmail.orEmpty()
    var password by remember { mutableStateOf("") }
    var businesses by remember { mutableStateOf<List<BusinessChoice>?>(null) }
    var chosen by remember { mutableStateOf<BusinessChoice?>(null) }
    var branches by remember { mutableStateOf<List<BranchInfo>>(emptyList()) }
    var branch by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val pending = remember { graph.unsentSales() }
    val current = graph.cloudBusinessId
    fun close() { if (busy == null) app.askSwitchBusiness = false }

    fun work(step: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = step; error = null
        scope.launch {
            runCatching { withContext(app.platform.io) { block() } }.onFailure { if (it !is SecondStepCancelled) error = cloudError(it) }
            busy = null
        }
    }

    suspend fun doSwitch(b: BusinessChoice, branchId: Long?) {
        // Con la verificación en dos pasos, el código va antes de cerrar la sesión de este negocio (después entra con el pase).
        SecondStepGate.run(b.name) { c, k -> CloudClient.verifyOwner(graph.cloudUrl, com.vitrinapos.net.AccountRequest(email, password, code = c, backup = k)) }
        busy = "Cambiando a ${b.name}…"
        val creds = graph.switchBusiness(password, b.id, branchId)
        withContext(kotlinx.coroutines.Dispatchers.Main) {
            app.signedOutReset()
            app.askSwitchBusiness = false
            app.toast("Listo: ahora trabajas en ${creds.businessName}")
        }
    }

    fun switchTo(b: BusinessChoice, branchId: Long?) = work("Cambiando a ${b.name}…") { doSwitch(b, branchId) }

    fun choose(b: BusinessChoice) {
        if (b.id == current) return
        chosen = b
        if (b.branches <= 1) { switchTo(b, null); return }
        work("Buscando las sucursales…") {
            val list = try { CloudClient.branches(graph.cloudUrl, email, password, b.id) } catch (e: HttpStatusException) { if (e.code == 404) emptyList() else throw e }
            if (list.size <= 1) doSwitch(b, list.firstOrNull()?.id)
            else { branches = list; branch = list.first().id }
        }
    }

    com.vitrinapos.ui.components.AppAlertDialog(
        onDismissRequest = ::close,
        title = { Text("Cambiar de negocio") },
        text = {
            Column(Modifier.touchVerticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Con la misma cuenta, sin escribir el correo otra vez.", fontSize = 13.sp, color = AppTheme.extra.muted)
                when {
                    pending > 0 -> Text(
                        "Este equipo tiene $pending ${if (pending == 1L) "cambio hecho" else "cambios hechos"} sin internet que todavía no llegan a la nube. " +
                            "Conéctate para enviarlos antes de cambiar de negocio.",
                        color = AppTheme.extra.warn, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(AppTheme.extra.warnSoft).padding(12.dp),
                    )
                    businesses == null -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Cloud, null, tint = AppTheme.extra.ok, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                            Text(email, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedTextField(
                            password, { password = it }, label = { Text("Contraseña de la cuenta") }, singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                        )
                    }
                    branches.size > 1 && chosen != null -> {
                        Text("¿En qué sucursal de ${chosen!!.name} trabaja este equipo?", fontWeight = FontWeight.SemiBold)
                        branches.forEach { b ->
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { branch = b.id }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = branch == b.id, onClick = { branch = b.id })
                                Icon(Icons.Rounded.Place, null, tint = AppTheme.extra.muted, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                                Text(b.name)
                            }
                        }
                    }
                    else -> businesses!!.forEach { b ->
                        val here = b.id == current
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(if (here) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                                .clickable(enabled = !here && busy == null) { choose(b) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Store, null, tint = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(b.name, fontWeight = FontWeight.Bold)
                                Text(listOfNotNull(b.planName.takeIf { it.isNotBlank() }?.let { "Plan $it" }, b.role,
                                    "${b.devices} ${if (b.devices == 1) "equipo" else "equipos"}").joinToString(" · "), fontSize = 12.sp, color = AppTheme.extra.muted)
                            }
                            if (here) Pill("Aquí", AppTheme.extra.ok, AppTheme.extra.okSoft)
                        }
                    }
                }
                if (pending == 0L) Text("Al cambiar, este equipo envía lo pendiente, cierra la sesión de este negocio y entra en el otro con sus datos.",
                    fontSize = 12.sp, color = AppTheme.extra.muted)
                busy?.let {
                    Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            when {
                pending > 0 -> {}
                businesses == null -> TextButton(enabled = password.isNotBlank() && busy == null, onClick = {
                    work("Buscando tus negocios…") {
                        val list = CloudClient.businesses(graph.cloudUrl, email, password)
                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                            businesses = list
                            if (list.none { it.id != current }) error = "Esta cuenta no tiene otros negocios. Puedes crear uno en Trabajo en red → Nube."
                        }
                    }
                }) { Text("Ver mis negocios") }
                branches.size > 1 && chosen != null -> TextButton(enabled = busy == null, onClick = { switchTo(chosen!!, branch) }) { Text("Entrar") }
                else -> {}
            }
        },
        dismissButton = { TextButton(enabled = busy == null, onClick = ::close) { Text("Cancelar", textAlign = TextAlign.Center) } },
    )
}
