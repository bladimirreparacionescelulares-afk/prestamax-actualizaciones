package com.vitrinapos.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.DeviceTypes
import com.vitrinapos.ui.components.rememberCopy
import com.vitrinapos.ui.theme.AppTheme

/**
 * Las páginas gratis para consultar un IMEI. Vitrina no las lee ni las mete en la app: copia el IMEI y abre la página
 * en el navegador, y ahí solo se pega. Por el correo no se puede saber el modelo ni si está en lista negra (Apple y
 * Google no lo dan): se hace por el IMEI.
 */
object ImeiLookup {
    data class Site(val emoji: String, val title: String, val note: String, val url: String)

    val MODEL = Site("🔎", "Modelo y datos del equipo", "imei.info · gratis", "https://www.imei.info/")
    val APPLE = Site("🍎", "Garantía de Apple", "checkcoverage.apple.com · gratis", "https://checkcoverage.apple.com/")
    val BLACKLIST = Site("🚫", "Lista negra (reportado robado)", "swappa.com · gratis, equipos de EE. UU.", "https://swappa.com/esn")

    /** Parece un equipo de Apple (la marca o el modelo lo dicen). */
    fun isApple(brand: String, model: String): Boolean =
        "apple" in brand.lowercase() || model.lowercase().let { "iphone" in it || "ipad" in it }

    /** Las páginas para este equipo: la de Apple solo si es de Apple. */
    fun sites(brand: String, model: String): List<Site> = listOfNotNull(MODEL, APPLE.takeIf { isApple(brand, model) }, BLACKLIST)

    /** Se ofrece "Consultar": en los celulares siempre; en los demás, solo si la serie es un IMEI (15 números). */
    fun canLookUp(deviceType: String, serial: String): Boolean {
        val s = serial.trim()
        if (s.isEmpty()) return false
        return deviceType == DeviceTypes.PHONE || (s.length == 15 && s.all { it.isDigit() })
    }
}

/**
 * "Consultar": un botón suave con la lupa. Al abrirlo copia el IMEI ([serial]) y muestra las páginas gratis; cada una se
 * abre en el navegador para pegarlo ahí.
 */
@Composable
fun ImeiLookupButton(serial: String, brand: String, model: String, modifier: Modifier = Modifier) {
    val app = LocalAppState.current
    val copy = rememberCopy()
    var open by remember { mutableStateOf(WorkshopPreview.lookup) }
    val sites = remember(brand, model) { ImeiLookup.sites(brand, model) }
    Box(modifier) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable { copy(serial.trim(), null); open = true }.padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(2.dp))
            Text("Consultar", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(open, { open = false }) {
            Text(
                "IMEI copiado ✓ · solo pégalo en la página", fontSize = 12.sp, color = AppTheme.extra.muted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            sites.forEach { site ->
                Row(
                    Modifier.fillMaxWidth().widthIn(min = 240.dp, max = 360.dp).clickable {
                        open = false
                        if (!app.platform.openUrl(site.url)) app.toast("Abre ${site.url} en el navegador")
                    }.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(site.emoji, fontSize = 18.sp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(site.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(site.note, fontSize = 12.sp, color = AppTheme.extra.muted)
                    }
                }
            }
        }
    }
}
