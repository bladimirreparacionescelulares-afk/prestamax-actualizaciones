package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.ExtraModule
import com.vitrinapos.data.ExtraModules
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Repository
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Los módulos del supermercado según el tipo de negocio (lo que aprobó el dueño): pedidos a domicilio, envases,
 * promociones, puntos y recetas. Lo que trae cada tipo, lo que no se le enciende solo a un negocio que ya trabajaba, que
 * lo que se usa nunca se esconde y que guardar solo lo que cambió no pierde lo que trae el tipo.
 */
class ModulosPorTipoTest {
    private val base = AppSettings()

    private fun mods(s: AppSettings) = listOf(s.modDelivery, s.modEnvases, s.modPromos, Loyalty.of(s).on, s.modRecipes)

    @Test
    fun loQueTraeCadaTipoNuevo() {
        // domicilio, envases, promociones, puntos, recetas
        assertEquals(listOf(true, true, true, false, false), mods(BusinessType.COLMADO.applyNew(base)))
        assertEquals(listOf(true, true, true, true, true), mods(BusinessType.SUPER.applyNew(base)))
        assertEquals(listOf(false, false, true, false, false), mods(BusinessType.HARDWARE.applyNew(base)))
        for (t in listOf(BusinessType.PHONES, BusinessType.REPAIR, BusinessType.CLOTHES, BusinessType.PHARMACY, BusinessType.SPA, BusinessType.CARWASH, BusinessType.OTHER))
            assertEquals(listOf(false, false, false, false, false), mods(t.applyNew(base)), "$t: todo apagado (se puede encender)")
        assertTrue(BusinessType.SUPER.apply(base).extraModsSet)
    }

    @Test
    fun losPuntosSoloSeEncienden_EnUnSupermercadoNuevo() {
        // Cambiar el tipo de un negocio que ya trabaja (apply) no toca los puntos.
        assertFalse(Loyalty.of(BusinessType.SUPER.apply(base)).on)
        // Si ya tenía su configuración de puntos (por ejemplo, apagados a propósito), applyNew no la pisa.
        val off = base.copy(loyalty = Loyalty.encode(Loyalty.Config(on = false, perAmount = 5_000)))
        assertEquals(off.loyalty, BusinessType.SUPER.applyNew(off).loyalty)
        val on = Loyalty.of(BusinessType.SUPER.applyNew(base))
        assertTrue(on.on); assertEquals(Loyalty.Config().perAmount, on.perAmount)
        assertEquals(null, Loyalty.problem(on))
    }

    @Test
    fun unNegocioQueYaTrabajaba_NoSeLeEnciendeNadaNuevoSalvoLosEnvases() {
        fun upgraded(type: String) = AppSettings.fromMap(mapOf("businessType" to type, "onboarded" to "true"))
        // Colmado y súper de antes: envases sí (no cambian nada hasta crear uno); domicilio, promociones y recetas, apagados.
        for (t in listOf("COLMADO", "SUPER")) upgraded(t).let {
            assertTrue(it.modEnvases, t); assertFalse(it.modDelivery, t); assertFalse(it.modPromos, t); assertFalse(it.modRecipes, t)
            assertFalse(Loyalty.of(it).on, t); assertFalse(it.extraModsSet)
        }
        upgraded("HARDWARE").let { assertFalse(it.modEnvases); assertFalse(it.modPromos); assertFalse(it.modRecipes) }
        upgraded("PHONES").let { assertFalse(it.modEnvases); assertFalse(it.modPromos) }
        // Sin tipo (las instalaciones de antes, con todo): todo encendido, como el taller.
        AppSettings.fromMap(emptyMap()).let { assertTrue(it.modEnvases); assertTrue(it.modPromos); assertTrue(it.modRecipes); assertTrue(it.modTaller) }
        // Lo que ya eligió se respeta.
        val chosen = AppSettings.fromMap(mapOf("businessType" to "COLMADO", "modEnvases" to "false", "modPromos" to "true"))
        assertFalse(chosen.modEnvases); assertTrue(chosen.modPromos)
        // Y vuelve igual de toMap.
        val s = BusinessType.SUPER.applyNew(base)
        assertEquals(s, AppSettings.fromMap(s.toMap()))
    }

    @Test
    fun loQueSeUsaNuncaSeEsconde() {
        val hw = BusinessType.HARDWARE.applyNew(base)
        assertFalse(ExtraModules.rowShown(hw, ExtraModule.ENVASES), "la ferretería no ve envases")
        assertFalse(ExtraModules.rowShown(hw, ExtraModule.RECIPES), "ni recetas")
        assertTrue(ExtraModules.rowShown(hw, ExtraModule.ENVASES, used = true), "salvo que ya tenga envases")
        assertTrue(ExtraModules.rowShown(hw, ExtraModule.RECIPES, used = true))
        assertFalse(ExtraModules.rowShown(hw.copy(modRecipes = true), ExtraModule.RECIPES), "encendido sin recetas (lo dejó otro tipo) ya no sale: se apaga solo una vez")
        assertTrue(ExtraModules.rowShown(hw, ExtraModule.DELIVERY)); assertTrue(ExtraModules.rowShown(hw, ExtraModule.PROMOS)); assertTrue(ExtraModules.rowShown(hw, ExtraModule.LOYALTY))
        assertFalse(ExtraModules.shown(hw, ExtraModule.ENVASES))
        assertTrue(ExtraModules.shown(hw, ExtraModule.ENVASES, used = true))
        // Apagado pero con promociones guardadas: se siguen viendo.
        val col = BusinessType.COLMADO.applyNew(base).copy(modPromos = false)
        assertFalse(ExtraModules.shown(col, ExtraModule.PROMOS)); assertTrue(ExtraModules.shown(col, ExtraModule.PROMOS, used = true))
        // Envases: solo colmado, súper y Otro (y sin tipo).
        for (t in BusinessType.entries) assertEquals(t in setOf(BusinessType.COLMADO, BusinessType.SUPER, BusinessType.OTHER), ExtraModules.applies(t, ExtraModule.ENVASES), "$t")
        assertTrue(ExtraModules.applies(null, ExtraModule.ENVASES))
        // Pedidos a domicilio: no en farmacia, lavadero ni masajes.
        assertFalse(ExtraModules.applies(BusinessType.PHARMACY, ExtraModule.DELIVERY)); assertTrue(ExtraModules.applies(BusinessType.OTHER, ExtraModule.DELIVERY))
    }

    @Test
    fun tiposDePromocionALaVista() {
        val simple = listOf(Promotions.XY, Promotions.COMBO, Promotions.CATEGORY)
        assertEquals(simple, ExtraModules.visiblePromoKinds(BusinessType.COLMADO.applyNew(base)))
        assertEquals(simple, ExtraModules.visiblePromoKinds(BusinessType.HARDWARE.applyNew(base)))
        assertEquals(simple, ExtraModules.visiblePromoKinds(BusinessType.PHONES.applyNew(base)))
        assertEquals(Promotions.kinds, ExtraModules.visiblePromoKinds(BusinessType.SUPER.applyNew(base)))
        assertEquals(Promotions.kinds, ExtraModules.visiblePromoKinds(base), "sin tipo, los 6")
        val col = BusinessType.COLMADO.applyNew(base)
        assertTrue(ExtraModules.morePromosOpen(col, Promotions.COUPON), "cambiar un cupón abre Más tipos")
        assertFalse(ExtraModules.morePromosOpen(col, Promotions.XY)); assertFalse(ExtraModules.morePromosOpen(col, null))
        assertFalse(ExtraModules.morePromosOpen(BusinessType.SUPER.applyNew(base), Promotions.COUPON))
    }

    /** Se guarda solo lo que cambió: elegir el tipo tiene que dejar bien lo que trae aunque una clave no se escriba. */
    @Test
    fun guardarSoloLoQueCambio_NoPierdeLoQueTraeElTipo() = runBlocking {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory("modulos-tipo").toFile()))
        // Sin tipo (todo encendido) → Supermercado: promociones y recetas ya estaban en true y no se escriben.
        r.updateSettings { BusinessType.SUPER.applyNew(it) }
        r.currentSettings().let { assertTrue(it.modPromos); assertTrue(it.modRecipes); assertTrue(it.modEnvases); assertTrue(Loyalty.of(it).on) }
        // Un colmado de antes (solo tenía guardado el tipo): envases sí, promociones no; al cambiar a súper, todo lo del súper.
        r.db.settingQueries.upsert("businessType", "COLMADO")
        listOf("modEnvases", "modPromos", "modRecipes", "extraModsSet", "modDelivery", "loyalty").forEach { k -> r.db.settingQueries.upsert(k, "") }
        r.currentSettings().let { assertTrue(it.modEnvases); assertFalse(it.modPromos); assertFalse(it.modRecipes); assertFalse(it.modDelivery) }
        r.updateSettings { BusinessType.SUPER.apply(it) }
        r.currentSettings().let { assertTrue(it.modEnvases); assertTrue(it.modPromos); assertTrue(it.modRecipes); assertTrue(it.modDelivery); assertFalse(Loyalty.of(it).on, "a uno que ya trabaja no se le encienden los puntos") }
        // Súper → ferretería: envases y recetas se apagan; promociones siguen.
        r.updateSettings { BusinessType.HARDWARE.apply(it) }
        r.currentSettings().let { assertFalse(it.modEnvases); assertTrue(it.modPromos); assertFalse(it.modRecipes); assertFalse(it.modDelivery) }
        // Encender a mano una cosa en la ferretería se guarda.
        r.updateSettings { it.copy(modDelivery = true) }
        assertTrue(r.currentSettings().modDelivery)
        r.close()
    }
}
