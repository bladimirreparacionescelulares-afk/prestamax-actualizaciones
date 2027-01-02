package com.vitrinapos.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.PrinterLink
import com.vitrinapos.platform.PrinterDevice
import com.vitrinapos.print.NetScan
import com.vitrinapos.print.NetworkPrinter
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.TextInput
import com.vitrinapos.ui.components.rememberSafeScope
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Nombre de cada forma de conexión en los botones (en el celular, corto para que quepan los tres). */
private fun linkTitle(link: String, desktop: Boolean) = when (link) {
    PrinterLink.NET -> if (desktop) "Red (cable o Wi-Fi)" else "Red"
    PrinterLink.BT -> "Bluetooth"
    else -> if (desktop) "USB o de la computadora" else "USB"
}

private fun linkIcon(link: String): ImageVector = when (link) {
    PrinterLink.NET -> Icons.Rounded.Lan
    PrinterLink.BT -> Icons.Rounded.Bluetooth
    else -> Icons.Rounded.Usb
}

/**
 * Elegir la impresora de este equipo (tickets o etiquetas): cómo está conectada (USB o de la computadora, red o
 * Bluetooth: solo lo que este equipo puede), buscarla o escribir su IP, y la prueba. [onPick] recibe el id, el nombre y
 * la conexión; [onLink] la conexión elegida aunque todavía no se elija impresora. Con [onTest] sale "Imprimir prueba"
 * (devuelve el motivo si no salió, o null).
 */
@Composable
fun PrinterPicker(
    printerId: String,
    printerName: String,
    storedLink: String,
    onLink: (String) -> Unit,
    onPick: (id: String, name: String, link: String) -> Unit,
    what: String = "impresora",
    onTest: (suspend () -> String?)? = null,
) {
    val app = LocalAppState.current
    val scope = rememberSafeScope()
    val desktop = app.platform.isDesktop
    val mac = desktop && app.platform.platformName.startsWith("Mac")
    val choices = app.platform.printerLinks
    val link = PrinterLink.resolve(storedLink, printerId, desktop).takeIf { it in choices } ?: choices.first()
    val savedNet = NetworkPrinter.parse(printerId)
    var found by remember(link) { mutableStateOf<List<PrinterDevice>?>(null) }
    var searching by remember(link) { mutableStateOf(false) }
    var host by remember { mutableStateOf(savedNet?.first ?: "") }
    var port by remember { mutableStateOf((savedNet?.second ?: NetworkPrinter.PORT).toString()) }
    var hostError by remember { mutableStateOf<String?>(null) }
    var scan by remember { mutableStateOf<NetScan?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var mine by remember { mutableStateOf<List<String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    var result by remember(printerId) { mutableStateOf<Pair<Boolean, String>?>(null) }

    LaunchedEffect(link) {
        if (link == PrinterLink.NET && mine == null) mine = runCatching { withContext(app.platform.io) { app.platform.localAddresses() } }.getOrDefault(emptyList())
    }

    fun search() {
        searching = true
        val go = {
            scope.launch {
                try {
                    found = runCatching { withContext(app.platform.io) { app.platform.listPrinters(link) } }
                        .getOrElse { app.toast("No se pudo buscar: ${it.message}"); emptyList() }
                } finally { searching = false }
            }
            Unit
        }
        if (link == PrinterLink.BT) app.requestPrinterPermission(go) else go()
    }

    fun scanNet() {
        scanning = true
        scope.launch {
            try {
                scan = withContext(app.platform.io) { app.platform.scanNetworkPrinters() }
                if (mine.isNullOrEmpty()) mine = withContext(app.platform.io) { app.platform.localAddresses() }
            } finally { scanning = false }
        }
    }

    fun useIp() {
        val addr = PrinterLink.parseAddress(host, port)
        if (addr == null) { hostError = "Escribe la IP como sale en la hoja de la impresora, por ejemplo 192.168.1.50"; return }
        hostError = null
        val (h, p) = addr
        host = h; port = p.toString()
        onPick(NetworkPrinter.id(h, p), "Red · " + (if (p == NetworkPrinter.PORT) h else "$h:$p"), PrinterLink.NET)
    }

    fun test() {
        val t = onTest ?: return
        app.withPrinterPermission(printerId) {
            testing = true; result = null
            scope.launch {
                try {
                    val err = t()
                    result = if (err == null) true to "Prueba enviada. Si salió el papel, la $what quedó lista." else false to err
                } finally { testing = false }
            }
        }
    }

    // ---- La impresora elegida y la prueba ----
    AppCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (printerId.isBlank()) Icons.Rounded.Print else linkIcon(PrinterLink.of(printerId, desktop)), null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(printerName.ifBlank { "Ninguna $what elegida" }, fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        printerId.isBlank() -> "Elige abajo cómo está conectada y búscala"
                        savedNet != null -> "Por la red · IP ${savedNet.first}, puerto ${savedNet.second}"
                        printerId.startsWith(PrinterLink.USB_PREFIX) -> "Por cable USB, sin instalarla en el sistema"
                        desktop -> "Instalada en esta computadora"
                        else -> "Bluetooth"
                    },
                    fontSize = 12.sp, color = AppTheme.extra.muted,
                )
            }
        }
        if (onTest != null) {
            Spacer(Modifier.height(10.dp))
            Button(onClick = ::test, enabled = printerId.isNotBlank() && !testing, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                if (testing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                else Text("Imprimir prueba")
            }
            result?.let { (ok, msg) ->
                Row(
                    Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (ok) AppTheme.extra.okSoft else AppTheme.extra.dangerSoft).padding(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, Modifier.size(18.dp), tint = if (ok) AppTheme.extra.ok else AppTheme.extra.danger)
                    Spacer(Modifier.width(8.dp))
                    Text(msg, fontSize = 13.sp)
                }
            }
        }
    }

    // ---- Cómo está conectada ----
    AppCard {
        Text("Cómo está conectada", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            choices.forEachIndexed { i, c ->
                SegmentedButton(
                    selected = link == c, onClick = { onLink(c) }, shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                    icon = {},
                ) { Text(linkTitle(c, desktop), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp) }
            }
        }
        Text(
            when (link) {
                PrinterLink.NET -> "Con cable de red (al router o al switch) o por Wi-Fi: se usa la dirección IP de la $what."
                PrinterLink.BT -> "Primero vincúlala en el Bluetooth del teléfono; después búscala aquí."
                else -> when {
                    mac -> "Las impresoras instaladas en esta Mac y las conectadas por cable USB (salen como USB directo, sin instalarlas)."
                    desktop -> "Las impresoras instaladas en esta computadora (con su programa o como \"Generic / Text Only\")."
                    else -> "Conectada por cable USB: en una tableta de caja, o en un celular con cable OTG."
                }
            },
            fontSize = 12.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(10.dp))

        if (link == PrinterLink.NET) {
            val nets = mine.orEmpty().map(PrinterLink::network).distinct()
            if (mine != null) Text(
                if (nets.isEmpty()) "Este equipo no está conectado a ninguna red. Conéctalo al Wi-Fi o al cable del local."
                else "Este equipo: ${mine.orEmpty().joinToString(", ")} (red ${nets.joinToString(" y ")})",
                fontSize = 12.sp, color = if (nets.isEmpty()) AppTheme.extra.danger else AppTheme.extra.muted,
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                TextInput(host, { host = it.trim(); hostError = null }, "IP de la $what", Modifier.weight(1f), keyboard = KeyboardType.Uri, placeholder = "192.168.1.50", error = hostError)
                TextInput(port, { port = it.filter(Char::isDigit).take(5) }, "Puerto", Modifier.width(96.dp), keyboard = KeyboardType.Number)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val pad = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                Button(onClick = ::useIp, enabled = host.isNotBlank(), modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = pad) { Text("Usar esta IP", maxLines = 1) }
                OutlinedButton(onClick = ::scanNet, enabled = !scanning, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), contentPadding = pad) {
                    Text(if (scanning) "Buscando…" else "Buscar en la red", maxLines = 1)
                }
            }
            // La IP escrita es de otra red (por ejemplo, la de fábrica 192.168.123.100): se avisa antes de probar.
            val typed = PrinterLink.parseAddress(host, port)?.first?.takeIf { h -> h.split('.').size == 4 && h.all { it.isDigit() || it == '.' } }
            if (typed != null && nets.isNotEmpty() && PrinterLink.network(typed) !in nets) Text(
                "Ojo: $typed es de la red ${PrinterLink.network(typed)} y este equipo está en ${nets.first()}. Así no se van a ver: " +
                    "cambia la IP de la $what (mira la guía) o conéctalas a la misma red.",
                fontSize = 13.sp, color = AppTheme.extra.warn, modifier = Modifier.padding(top = 8.dp),
            )
            if (scanning) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Buscando en ${nets.ifEmpty { listOf("la red") }.joinToString(" y ")}… tarda unos segundos.", fontSize = 13.sp, color = AppTheme.extra.muted)
            }
            scan?.takeIf { !scanning }?.let { s ->
                if (s.found.isEmpty()) Text(
                    if (s.networks.isEmpty()) "Este equipo no está en ninguna red: conéctalo al Wi-Fi o al cable del local."
                    else "No se encontró ninguna $what en ${s.networks.joinToString(" y ")}. Revisa que esté encendida, con el cable de red puesto, o escribe su IP arriba.",
                    fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 10.dp),
                )
                else {
                    Text("Encontradas en la red", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                    s.found.forEach { f ->
                        val id = NetworkPrinter.id(f.host, f.port)
                        PrinterRow(f.name, "Red · ${f.host}:${f.port}" + if (f.escPos) " · impresora de tickets" else "", printerId == id) {
                            host = f.host; port = f.port.toString()
                            onPick(id, f.name, PrinterLink.NET)
                        }
                    }
                }
            }
        } else {
            OutlinedButton(onClick = ::search, enabled = !searching, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Text(if (searching) "Buscando…" else if (link == PrinterLink.BT) "Ver impresoras Bluetooth" else "Buscar impresoras")
            }
            found?.let { list ->
                if (list.isEmpty()) Text(
                    when {
                        link == PrinterLink.BT -> "No hay impresoras vinculadas. Vincúlala en el Bluetooth del teléfono y vuelve a buscar."
                        mac -> "No se encontró ninguna. Revisa que esté encendida y con el cable USB puesto. Si aun así no sale, agrégala en Ajustes del Sistema → Impresoras y escáneres y vuelve a buscar."
                        desktop -> "No se encontró ninguna. Instala la impresora en la computadora (con su programa, o como \"Generic / Text Only\") y vuelve a buscar."
                        else -> "No se ve ninguna impresora USB. Revisa el cable (en un celular, el cable OTG) y que esté encendida."
                    },
                    fontSize = 13.sp, color = AppTheme.extra.muted, modifier = Modifier.padding(top = 8.dp),
                )
                list.forEach { p -> PrinterRow(p.name, p.detail, printerId == p.id) { onPick(p.id, p.name, link) } }
            }
        }
    }

    if (link == PrinterLink.NET) AppCard(color = MaterialTheme.colorScheme.surfaceContainer) {
        Text("¿Cómo sé la IP de la $what?", fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            "Apágala, deja presionado el botón FEED (el de avanzar papel) y enciéndela: casi todas imprimen una hoja de prueba con su IP.\n\n" +
                "La $what y este equipo tienen que estar en la misma red: los tres primeros números iguales (por ejemplo 192.168.1.50 y 192.168.1.23).\n\n" +
                "Muchas vienen de fábrica con 192.168.123.100 (Xprinter) o 192.168.1.87. Si la suya no es de tu red, se cambia con el programa del fabricante (mira la guía).",
            fontSize = 13.sp, color = AppTheme.extra.muted,
        )
    }
}

/** Una impresora en la lista, con el punto de elegida. */
@Composable
private fun PrinterRow(name: String, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (selected) MaterialTheme.colorScheme.primary else AppTheme.extra.line))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            if (detail.isNotBlank()) Text(detail, fontSize = 12.sp, color = AppTheme.extra.muted)
        }
    }
}
