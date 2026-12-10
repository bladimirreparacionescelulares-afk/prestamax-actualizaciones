package com.vitrinapos

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Time
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Pantalla para clientes: la caja manda a la nube la compra que se está cobrando (sin datos del cliente) para que la
 * TV la muestre. Solo con la pantalla encendida, "Su compra en vivo" activo y una plantilla que la muestre (la pantalla
 * completa no la muestra); si ninguna TV está mirando, deja de
 * mandar un minuto. Nunca traba la caja: se manda aparte y si falla no pasa nada.
 */
class TvLive(private val app: AppState) {
    private var pausedUntil = 0L
    private var lastSent = ""
    /** Después de cobrar, la TV muestra "Gracias" unos segundos: el carrito vacío no se manda enseguida. */
    private var paidAt = 0L

    /** El área de la última compra que se mandó (para que al vaciarla se quite de la TV de esa misma área). */
    private var lastArea: Long? = null

    /**
     * Áreas del negocio: el área de la compra, para que la vea la TV de esa área. La de la caja si usa una sola; si no,
     * la de los productos cuando son todos de la misma. null = sin áreas o de varias (la ven todas las TV).
     */
    private fun areaOf(lines: List<com.vitrinapos.data.CartLine>): Long? {
        val s = app.settingsNow
        if (!s.areasOn) return null
        com.vitrinapos.data.Areas.deviceAreas(s, app.repo.deviceId).singleOrNull()?.let { return it }
        if (lines.isEmpty()) return lastArea
        return com.vitrinapos.data.Areas.saleArea(lines.map { it.areaId })?.takeIf { it != com.vitrinapos.data.Areas.MIXED }
    }

    /** Turno que se está atendiendo (0 = ninguno). Se guarda en este equipo. */
    var turn by mutableStateOf(app.repo.metaGet("tv.turn")?.toIntOrNull() ?: 0)
        private set

    private fun enabled(): Boolean {
        val s = app.settingsNow
        // Con la pantalla completa (solo videos y fotos) la TV no muestra la compra: no se gasta internet en mandarla.
        return app.graph.cloud != null && s.tvCode.isNotBlank() && s.tvLiveCart && CustomerTv.showsLive(s.tvTemplate) && app.planHas("pantalla")
    }

    /**
     * Lo que marca la báscula para la TV ("1.250 lb"), si esta caja eligió mostrarlo: solo pesos quietos (mientras se
     * mueve no se manda nada, así no se gasta internet), vacío en cero o sin báscula.
     */
    private fun weightFor(ui: LiveScaleService.Ui): String? {
        val s = app.settingsNow
        if (!s.liveScaleOn || !s.liveScaleTv || !ui.live) return ""
        val r = ui.shown ?: return ""
        return when (r.state) {
            com.vitrinapos.data.LiveScale.State.STABLE -> com.vitrinapos.data.Scale.fmt3(r.weight) + " " + r.unit
            com.vitrinapos.data.LiveScale.State.MOTION -> null
            else -> ""
        }
    }

    /** Sigue el carrito (y el peso de la báscula, si se muestra) mientras la app está abierta. */
    suspend fun run() {
        val weights = app.liveScale.state.map { weightFor(it) }.filterNotNull().distinctUntilChanged()
        combine(snapshotFlow { Triple(app.cart.toList(), app.cartInsurance, app.cartDiscount) }, weights) { c, w -> c to w }.collectLatest { (cart, weight) ->
            val (lines, ins, discount) = cart
            delay(400)
            if (!enabled()) return@collectLatest
            if (lines.isEmpty() && weight.isEmpty() && Time.now() - paidAt < 7_000) return@collectLatest
            val total = app.repo.totalsFor(lines, discount).total
            send(CustomerTv.cartFrom(lines, discount, ins, total, weight), areaOf(lines))
        }
    }

    /** Se cobró la venta del carrito: la TV dice "Gracias" con el total y después la quita sola. */
    fun paid() {
        if (!enabled() || app.cart.isEmpty()) return
        val total = app.repo.totalsFor(app.cart.toList(), app.cartDiscount).total
        val c = CustomerTv.cartFrom(app.cart.toList(), app.cartDiscount, app.cartInsurance, total).copy(state = CustomerTv.PAID)
        paidAt = Time.now()
        val area = areaOf(app.cart.toList())
        app.scope.launch { send(c, area, force = true) }
    }

    private suspend fun send(c: CustomerTv.LiveCart, area: Long?, force: Boolean = false) {
        val key = "$area:$c"
        if (key == lastSent) return
        if (!force && Time.now() < pausedUntil) return
        val cloud = app.graph.cloud ?: return
        // La compra cambió de área (otra caja de varias áreas): la TV de la anterior deja de mostrarla.
        val before = lastArea
        if (before != null && before != area && c.lines.isNotEmpty()) runCatching { cloud.tvLive(CustomerTv.LiveReq(CustomerTv.cartFrom(emptyList(), 0, null, 0), area = before)) }
        runCatching { cloud.tvLive(CustomerTv.LiveReq(c, area = area)) }.onSuccess { r ->
            lastSent = key
            if (c.lines.isNotEmpty() || area != null) lastArea = area
            // Ninguna TV mirando: no se gasta internet en un rato.
            pausedUntil = if (r.active) 0 else Time.now() + 60_000
        }
    }

    /** Cambia el turno que se ve en la TV. */
    fun callTurn(n: Int) {
        turn = n.coerceIn(0, 9999)
        runCatching { app.repo.metaPut("tv.turn", turn.toString()) }
        val cloud = app.graph.cloud ?: return
        app.scope.launch { runCatching { cloud.tvLive(CustomerTv.LiveReq(turn = turn)) } }
    }
}
