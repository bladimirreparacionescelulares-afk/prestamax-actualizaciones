package com.vitrinapos

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.promoList
import com.vitrinapos.data.promoUsage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

/**
 * Promociones en el carrito (74): las promociones del negocio, el cupón escrito y lo que se aplica ahora. La caja las
 * aplica sola: el carrito sigue con los precios de siempre y aquí se calcula lo rebajado (debajo de cada línea, en los
 * totales y en las líneas que se cobran). Sin promociones, todo queda igual que antes.
 */
class PromoCart(private val app: AppState) {
    /** El cupón que dijo el cliente ("" = ninguno). Se borra al vaciar el carrito. */
    var coupon by mutableStateOf("")
    /** Lo cargado de la base (promociones, productos y usos). No es estado de Compose: las pantallas lo siguen con [observe]. */
    private class Loaded(val promos: List<Promotions.Promo> = emptyList(), val products: Map<Long, com.vitrinapos.db.Product> = emptyMap(), val usage: Promotions.Usage = Promotions.Usage())
    private val loaded = kotlinx.coroutines.flow.MutableStateFlow(Loaded())
    val promos: List<Promotions.Promo> get() = loaded.value.promos
    private val usage get() = loaded.value.usage
    private val products get() = loaded.value.products
    /** La hora (cada 30 s): las promociones por horario y por día empiezan y terminan solas. Las pruebas la cambian. */
    var now by mutableStateOf(com.vitrinapos.data.Time.now())
    /** Las pruebas fijan la hora (no la pone el reloj). */
    var fixedClock = false
    private var started = false
    /**
     * Para las pantallas que muestran lo rebajado: se vuelven a dibujar cuando llegan las promociones. (Con estado de Compose
     * creado en el primer dibujo de la app, lo que llegaba antes de terminarlo no siempre les avisaba.)
     */
    @androidx.compose.runtime.Composable
    fun observe() { start(); loaded.collectAsState().value }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun start() {
        if (started) return
        started = true
        app.scope.launch {
            snapshotFlow { app.repo }.flatMapLatest { repo ->
                combine(repo.promosVersion, repo.products, snapshotFlow { app.cartClient?.id }) { _, ps, client -> Triple(repo, ps, client) }
            }.collect { (repo, ps, client) ->
                val list = runCatching { repo.promoList() }.getOrDefault(emptyList())
                val u = if (list.isEmpty()) Promotions.Usage() else runCatching { repo.promoUsage(client) }.getOrDefault(Promotions.Usage())
                loaded.value = Loaded(list, ps.associateBy { it.id }, u)
            }
        }
        app.scope.launch { while (true) { delay(30_000); if (!fixedClock) Snapshot.withMutableSnapshot { now = com.vitrinapos.data.Time.now() } } }
    }

    // Lo último calculado y con qué (se lee el estado cada vez, para que quien lo muestra se vuelva a dibujar; el cálculo
    // solo se repite si algo cambió).
    private var lastKey: List<Any?>? = null
    private var lastRefs: List<Any?> = emptyList()
    private var last = Promotions.Result()

    /** Lo que se aplica ahora al carrito (vacío si no hay promociones). */
    val result: Promotions.Result get() {
        start()
        val ps = promos
        val cart = app.cart.toList()
        val products = products
        val usage = usage
        // Las listas grandes (promociones, productos, usos) se comparan por referencia: cambian enteras al recargarse.
        val refs = listOf(ps, products, usage)
        val key = listOf(cart, now, app.cartClient?.id, coupon)
        synchronized(this) {
            if (key == lastKey && refs.size == lastRefs.size && refs.indices.all { refs[it] === lastRefs[it] }) return last
            val r = if (ps.isEmpty() || cart.isEmpty()) Promotions.Result()
                else Promotions.apply(cart.mapIndexed { i, l -> Promotions.itemOf(i, l, l.productId?.let(products::get)) }, ps, now, app.cartClient?.id, coupon, usage)
            lastKey = key; lastRefs = refs; last = r
            return r
        }
    }

    /** ¿Hay promociones o cupones en el negocio? (para mostrar el campo del cupón). */
    val any: Boolean get() { start(); return promos.isNotEmpty() }
    val anyCoupon: Boolean get() { start(); return promos.any { it.kind == Promotions.COUPON } }

    /** Las líneas que se cobran: con lo rebajado por las promociones y el cupón (iguales al carrito si no hay). */
    fun lines(): List<CartLine> = Promotions.saleLines(app.cart.toList(), result)

    fun clear() { coupon = "" }

    /** Vuelve a leer las promociones ya (al guardar una, sin esperar). */
    fun refresh() { app.scope.launch { val list = runCatching { app.repo.promoList() }.getOrDefault(emptyList()); loaded.value = Loaded(list, loaded.value.products, loaded.value.usage) } }
}
