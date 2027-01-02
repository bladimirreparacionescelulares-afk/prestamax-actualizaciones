package com.vitrinapos.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vitrinapos.AppState
import com.vitrinapos.LocalAppState
import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.ExtraModule
import com.vitrinapos.data.ExtraModules
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.allRecipes
import com.vitrinapos.data.promoList
import com.vitrinapos.data.recipesVersion
import com.vitrinapos.ui.components.AppCard
import com.vitrinapos.ui.components.Pill
import com.vitrinapos.ui.theme.AppTheme
import kotlinx.coroutines.withContext

// ================= Módulos del supermercado por tipo de negocio =================

/** Lo que el negocio ya usa de los módulos del supermercado (con eso se ven aunque estén apagados). */
data class ExtraUse(val envases: Boolean = false, val promos: Boolean = false, val recipes: Boolean = false) {
    fun of(m: ExtraModule): Boolean = when (m) {
        ExtraModule.ENVASES -> envases
        ExtraModule.PROMOS -> promos
        ExtraModule.RECIPES -> recipes
        ExtraModule.DELIVERY, ExtraModule.LOYALTY -> false
    }
}

/** Si hay promociones guardadas (se vuelve a leer cuando cambian, aquí o en otro equipo). */
@Composable
fun rememberHasPromos(): Boolean {
    val app = LocalAppState.current
    val version by app.repo.promosVersion.collectAsState()
    val has by produceState(false, version) { value = runCatching { app.repo.promoList().isNotEmpty() }.getOrDefault(false) }
    return has
}

/** Si algún producto tiene receta. */
@Composable
fun rememberHasRecipes(): Boolean {
    val app = LocalAppState.current
    val flow = remember(app.repo) { app.repo.recipesVersion() }
    val version by flow.collectAsState(-1L)
    val has by produceState(false, version) {
        value = runCatching { withContext(app.platform.io) { app.repo.allRecipes().any { it.mode.isNotBlank() } } }.getOrDefault(false)
    }
    return has
}

@Composable
fun rememberExtraUse(): ExtraUse = ExtraUse(
    envases = rememberEnvaseCatalog().types.isNotEmpty(),
    promos = rememberHasPromos(),
    recipes = rememberHasRecipes(),
)

/** Si se ven los botones y menús del módulo: encendido o ya en uso. */
@Composable
fun AppState.extraShown(m: ExtraModule): Boolean {
    val used = when (m) {
        ExtraModule.ENVASES -> rememberEnvaseCatalog().types.isNotEmpty()
        ExtraModule.PROMOS -> rememberHasPromos()
        ExtraModule.RECIPES -> rememberHasRecipes()
        ExtraModule.DELIVERY, ExtraModule.LOYALTY -> false
    }
    return ExtraModules.shown(settings, m, used)
}

/** Para las pruebas: que "Nuevo" salga o no, sin depender de si este equipo ya abrió Módulos. */
object ExtraModulesPreview {
    var fresh: Boolean? = null
}

/**
 * Las filas de Configuración → Módulos para pedidos a domicilio, envases, promociones, puntos y recetas: solo las que le
 * aplican a este tipo de negocio, las encendidas y las que ya se usan. "Nuevo" sale la primera vez que este equipo abre
 * Módulos. Los puntos se encienden aquí y se ajustan (cuánto vale cada punto) en Puntos para clientes.
 */
@Composable
fun ExtraModuleRows(d: AppSettings, saved: AppSettings, closedType: Boolean, onChange: (AppSettings) -> Unit) {
    val app = LocalAppState.current
    val use = rememberExtraUse()
    val fresh = remember { ExtraModulesPreview.fresh ?: (app.repo.meta.value[SEEN_KEY] == null) }
    LaunchedEffect(Unit) { runCatching { withContext(app.platform.io) { app.repo.metaPut(SEEN_KEY, "1") } } }
    // La regla única: le aplica a su tipo o ya se usa (un interruptor que quedó encendido de otro tipo no saca la fila).
    fun show(m: ExtraModule) = ExtraModules.rowShown(d, m, use.of(m) || m.feature in app.usedNow)
    fun sub(m: ExtraModule, text: String, what: String) =
        if (!ExtraModules.isOn(d, m) && use.of(m)) "Ya tienes $what: se siguen viendo aunque lo apagues" else text

    // Pedidos a domicilio (77): en todos los planes (son ventas); de entrada en el colmado y el supermercado.
    if (show(ExtraModule.DELIVERY)) ExtraSwitchRow("Pedidos a domicilio", "Pedidos por WhatsApp o llamada, mensajeros, cobro en la puerta y su cuadre",
        d.modDelivery, fresh, "mod-delivery") { onChange(d.copy(modDelivery = it)) }
    if (show(ExtraModule.ENVASES)) ExtraSwitchRow("Envases retornables",
        sub(ExtraModule.ENVASES, "Cascos, botellas y huacales con depósito: se cobran aparte y se devuelven", "envases"),
        d.modEnvases, fresh, "mod-envases") { onChange(d.copy(modEnvases = it)) }
    if (show(ExtraModule.PROMOS)) ExtraSwitchRow("Promociones",
        sub(ExtraModule.PROMOS, if (ExtraModules.allPromoKinds(d)) "3x2, combos, descuentos, cupones y por horario: la caja las aplica sola"
            else "3x2, combos y % a una categoría: la caja las aplica sola", "promociones"),
        d.modPromos, fresh, "mod-promos") { onChange(d.copy(modPromos = it)) }
    if (show(ExtraModule.LOYALTY)) {
        val c = Loyalty.of(d)
        ExtraSwitchRow("Puntos para clientes", "Ganan puntos al comprar y pagan con ellos. Cuánto vale cada punto, en Puntos para clientes",
            c.on, fresh, "mod-puntos") { onChange(d.copy(loyalty = Loyalty.encode(c.copy(on = it)))) }
    }
    if (show(ExtraModule.RECIPES)) ExtraSwitchRow("Recetas y producción",
        sub(ExtraModule.RECIPES, "Lo que lleva cada producto, producir por tandas (pan, bizcochos) y lo que se prepara al venderlo", "recetas"),
        d.modRecipes, fresh, "mod-recetas") { onChange(d.copy(modRecipes = it)) }
}

private const val SEEN_KEY = "extraModsSeen"

/** Como SwitchRow, con "Nuevo" al lado del nombre. */
@Composable
private fun ExtraSwitchRow(title: String, sub: String, checked: Boolean, fresh: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    AppCard(onClick = { onChange(!checked) }, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp), modifier = Modifier.testTag(tag)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.SemiBold)
                    if (fresh) {
                        Spacer(Modifier.width(8.dp))
                        Pill("Nuevo", MaterialTheme.colorScheme.primary, AppTheme.extra.okSoft, Modifier.testTag("$tag-nuevo"))
                    }
                }
                Text(sub, fontSize = 12.sp, color = AppTheme.extra.muted)
            }
            Switch(checked, onChange, modifier = Modifier.testTag("$tag-switch"))
        }
    }
}
