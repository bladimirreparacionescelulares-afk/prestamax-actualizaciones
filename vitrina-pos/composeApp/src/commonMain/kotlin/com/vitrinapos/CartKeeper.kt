package com.vitrinapos

import androidx.compose.runtime.snapshotFlow
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.ControlledRx
import com.vitrinapos.data.SaleInsurance
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashPlanSale
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** La venta en curso tal como se guarda en este equipo. Del cliente solo se guarda su número. */
@Serializable
internal data class SavedCart(
    val userId: Long? = null,
    val savedAt: Long = 0,
    val lines: List<CartLine> = emptyList(),
    val clientId: Long? = null,
    val discount: Long = 0,
    val quoteId: Long? = null,
    val washId: Long? = null,
    val washPlan: WashPlanSale? = null,
    val insurance: SaleInsurance? = null,
    val rx: ControlledRx? = null,
    /** Venta al por mayor (85): toda la venta por mayor y quién lo dejó. */
    val wholesale: Boolean = false,
    val wholesaleBy: String = "",
)

/**
 * Guarda el carrito en este equipo. En un celular con poca memoria, Android puede cerrar la app mientras
 * se toma la foto de un producto y la venta a medias se perdía. Ahora se vuelve a poner si quien la hacía
 * entra otra vez dentro de 12 horas. Se borra al cobrar o al vaciar el carrito.
 * No se guardan los pagos ya aplicados (tarjetas de regalo, depósitos): se vuelven a poner al cobrar.
 */
internal object CartKeeper {
    const val KEY = "cart.saved"
    const val MAX_AGE = 12 * 3_600_000L
    private val json = Json { ignoreUnknownKeys = true }

    /** Se intenta recuperar una sola vez por arranque de la app (no cada vez que se vuelve a dibujar la pantalla). */
    private val restoreTried = java.util.concurrent.atomic.AtomicBoolean(false)

    fun snapshot(app: AppState) = SavedCart(
        lines = app.cart.toList(), clientId = app.cartClient?.id, discount = app.cartDiscount, quoteId = app.cartQuoteId,
        washId = app.cartWashId, washPlan = app.cartWashPlan, insurance = app.cartInsurance, rx = app.cartRx,
        wholesale = app.cartWholesale, wholesaleBy = app.cartWholesaleBy,
    )

    fun encode(c: SavedCart): String = json.encodeToString(SavedCart.serializer(), c)

    fun decode(raw: String?): SavedCart? =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(SavedCart.serializer(), it) }.getOrNull() }

    /** Si una venta guardada se puede recuperar: no está vacía y es de las últimas 12 horas. */
    fun fresh(c: SavedCart?, now: Long = Time.now()): Boolean = c != null && c.lines.isNotEmpty() && now - c.savedAt in 0..MAX_AGE

    /** Recupera la venta guardada (si toca) y después guarda cada cambio del carrito. Corre mientras la app está abierta. */
    @OptIn(FlowPreview::class)
    suspend fun keep(app: AppState) {
        val repo = app.repo
        val io = app.platform.io
        val saved = decode(runCatching { withContext(io) { repo.metaGet(KEY) } }.getOrNull())
        val firstTime = restoreTried.compareAndSet(false, true)
        if (firstTime && fresh(saved)) {
            // Sin usuarios configurados se recupera al momento; con usuarios, cuando entra alguien y solo si es quien la hacía.
            val noUsers = com.vitrinapos.data.Hr.loginUsers(repo.users.value).isEmpty()
            val who = if (noUsers) null else repo.currentUser.filterNotNull().first().id
            if (who == saved!!.userId && app.cart.isEmpty()) restore(app, saved)
        }
        // Hay algo guardado que habría que borrar si el carrito queda vacío.
        var stored = saved != null
        snapshotFlow { snapshot(app) }
            // Vacío (venta cobrada o carrito vaciado) se borra enseguida; los cambios se juntan un momento.
            .debounce { if (it.lines.isEmpty()) 0L else 800L }
            .collect { now ->
                if (now.lines.isEmpty()) {
                    if (stored) { write(app, ""); stored = false }
                } else {
                    val user = repo.currentUser.value?.id ?: app.lockedUserId
                    write(app, encode(now.copy(userId = user, savedAt = Time.now())))
                    stored = true
                }
            }
    }

    private suspend fun write(app: AppState, value: String) {
        runCatching { withContext(app.platform.io) { app.repo.metaPut(KEY, value) } }
    }

    private suspend fun restore(app: AppState, c: SavedCart) {
        val client = c.clientId?.let { id -> runCatching { app.repo.clientById(id) }.getOrNull() }
        app.cart.addAll(c.lines)
        app.cartClient = client
        app.cartDiscount = c.discount
        app.cartQuoteId = c.quoteId
        app.cartWashId = c.washId
        app.cartWashPlan = c.washPlan
        app.cartInsurance = c.insurance
        app.cartRx = c.rx
        app.cartWholesale = c.wholesale; app.cartWholesaleBy = c.wholesaleBy
        app.toast("Se recuperó la venta que estaba en el carrito")
    }
}
