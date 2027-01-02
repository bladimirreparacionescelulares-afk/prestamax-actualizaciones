package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessCopy
import com.vitrinapos.data.BusinessFeatures
import com.vitrinapos.data.BusinessType
import com.vitrinapos.data.Feature
import com.vitrinapos.data.FeatureCtx
import com.vitrinapos.data.Fiados
import com.vitrinapos.data.Op
import com.vitrinapos.data.OpRules
import com.vitrinapos.data.PlanModules
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.TypeFit
import com.vitrinapos.data.WhatsAppAuto
import com.vitrinapos.data.fiadoConfNow
import com.vitrinapos.data.saveFiadoConf
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * La regla única de qué ve cada tipo de negocio ([BusinessFeatures]): la tabla que aprobó el dueño, los extras comprados, lo
 * que ya tiene datos y el ajuste una sola vez de los negocios que ya existen ([TypeFit]).
 */
class QueVeCadaTipoTest {
    /**
     * La tabla aprobada, copiada aquí a mano de la imagen (no de BusinessFeatures): "1" lo trae encendido, "o" no sale pero lo
     * puede encender, "-" no lo ve nunca. Columnas: Celulares, Taller, Colmado, Súper, Ferretería, Ropa, Farmacia, Masajes,
     * Lavadero, Otro.
     */
    private val approved = mapOf(
        Feature.TALLER to "11-------o",
        Feature.IMEI to "11-------o",
        Feature.VARIANTS to "1---11---o",
        Feature.FIADOS to "oo-------o",
        Feature.QUOTES to "11--1oo--1",
        Feature.LABELS to "1111111--1",
        Feature.SCALE to "--111----1",
        Feature.MEASURE to "----1o---1",
        Feature.PACKS to "o-111o1--1",
        Feature.SPA to "-------1-o",
        Feature.CARWASH to "--------1o",
        Feature.PHARMA to "------1--o",
        Feature.INSURANCE to "------1--o",
        Feature.DELIVERY to "oo11oo---o",
        Feature.ENVASES to "--11-----o",
        Feature.PROMOS to "oo111oo--o",
        Feature.RECIPES to "--o1-----o",
        Feature.LOYALTY to "ooo1oooooo",
        Feature.WHOLESALE to "ooooooo--o",
        Feature.AREAS to "--ooo----o",
        Feature.ORDERS to "ooooooo--o",
        Feature.BOOKINGS to "-------11-",
        Feature.MEMBERSHIPS to "-------11-",
        Feature.CUSTOMER_TV to "ooooooo-1o",
        Feature.HR to "1111111111",
        Feature.BANKS to "1111111111",
        Feature.PONCHADOR to "1111111111",
    )
    private val types = listOf(BusinessType.PHONES, BusinessType.REPAIR, BusinessType.COLMADO, BusinessType.SUPER, BusinessType.HARDWARE,
        BusinessType.CLOTHES, BusinessType.PHARMACY, BusinessType.SPA, BusinessType.CARWASH, BusinessType.OTHER)

    private fun fresh(t: BusinessType) = t.applyNew(AppSettings())

    @Test
    fun cadaTipoVeLoDeLaTablaAprobada() {
        assertEquals(Feature.entries.toSet(), approved.keys, "la prueba cubre todo")
        for ((i, t) in types.withIndex()) for (f in Feature.entries) {
            val cell = approved.getValue(f)[i]
            val ctx = FeatureCtx(fresh(t))
            assertEquals(cell == '1', BusinessFeatures.shown(ctx, f), "$t · $f: lo ve de entrada")
            assertEquals(cell != '-', BusinessFeatures.offered(ctx, f), "$t · $f: se le ofrece")
            // Lo que se puede encender, encendido, se ve.
            if (cell == 'o' && f in setOf(Feature.TALLER, Feature.IMEI, Feature.VARIANTS, Feature.QUOTES, Feature.SPA, Feature.CARWASH, Feature.PHARMA)) {
                val on = when (f) {
                    Feature.TALLER -> ctx.s.copy(modTaller = true)
                    Feature.IMEI -> ctx.s.copy(modImei = true)
                    Feature.VARIANTS -> ctx.s.copy(modVariants = true)
                    Feature.QUOTES -> ctx.s.copy(modQuotes = true)
                    Feature.SPA -> ctx.s.copy(modSpa = true)
                    Feature.CARWASH -> ctx.s.copy(modCarwash = true)
                    else -> ctx.s.copy(modPharma = true)
                }
                assertTrue(BusinessFeatures.shown(FeatureCtx(on), f), "$t · $f: encendido se ve")
            }
            if (cell == 'o' && f == Feature.FIADOS) assertTrue(BusinessFeatures.shown(ctx.copy(fiadosOn = true), f), "$t: fiados encendidos se ven")
        }
    }

    @Test
    fun encendidoDeOtroTipoNoSeVe() {
        // Un spa que antes fue tienda de celulares: taller, IMEI, variantes, cotizaciones, etiquetas y fiados encendidos.
        val spa = fresh(BusinessType.SPA).copy(modTaller = true, modImei = true, modVariants = true, modQuotes = true, modLabels = true).copy(ordersOn = true)
        val ctx = FeatureCtx(spa, fiadosOn = true)
        for (f in listOf(Feature.TALLER, Feature.IMEI, Feature.VARIANTS, Feature.QUOTES, Feature.LABELS, Feature.FIADOS, Feature.ORDERS))
            assertFalse(BusinessFeatures.shown(ctx, f), "un spa no ve $f aunque el interruptor siga encendido")
        assertEquals(listOf(Feature.TALLER, Feature.IMEI, Feature.VARIANTS, Feature.FIADOS, Feature.QUOTES, Feature.LABELS, Feature.ORDERS), BusinessFeatures.leftovers(ctx))
        // Sin tipo (instalaciones de antes): todo se ofrece y decide el interruptor, como siempre.
        val old = AppSettings()
        assertTrue(BusinessFeatures.shown(FeatureCtx(old), Feature.TALLER)); assertTrue(BusinessFeatures.shown(FeatureCtx(old), Feature.IMEI))
        assertTrue(BusinessFeatures.leftovers(FeatureCtx(old, fiadosOn = true)).isEmpty())
    }

    @Test
    fun extraCompradoYDatosViejos() {
        val spa = fresh(BusinessType.SPA)
        // El panel le vendió el taller (y lo encendió): lo ve, lo puede apagar en Módulos y con él "Equipo listo".
        val extra = FeatureCtx(spa.copy(modTaller = true), extras = listOf(PlanModules.WORKSHOP), plan = listOf(PlanModules.SPA, PlanModules.WORKSHOP))
        assertTrue(BusinessFeatures.shown(extra, Feature.TALLER)); assertTrue(BusinessFeatures.offered(extra, Feature.TALLER))
        assertTrue(WhatsAppAuto.applies(WhatsAppAuto.Tpl.REPAIR_READY, extra))
        assertFalse(BusinessFeatures.shown(extra.copy(s = spa), Feature.TALLER), "apagado por el dueño: no se ve")
        assertTrue(BusinessFeatures.offered(extra.copy(s = spa), Feature.TALLER), "pero la fila sigue para encenderlo")
        assertTrue(BusinessFeatures.leftovers(extra).isEmpty(), "un extra comprado no se apaga solo")
        // Fiados viejos: los sigue viendo aunque estén apagados, y la fila sale para poder apagarlos.
        val old = FeatureCtx(spa, fiadosOn = false, used = setOf(Feature.FIADOS))
        assertTrue(BusinessFeatures.shown(old, Feature.FIADOS)); assertTrue(BusinessFeatures.offered(old, Feature.FIADOS))
        assertTrue(Fiados.rowShown(spa.businessType, on = true, used = true))
        assertFalse(Fiados.rowShown(spa.businessType, on = true, used = false), "encendido sin fiados (de otro tipo) no saca la fila")
        // Con el plan: lo que el plan no trae no se ve (salvo los fiados que ya existen).
        val phones = FeatureCtx(fresh(BusinessType.PHONES), fiadosOn = true, plan = listOf(PlanModules.SALES))
        assertFalse(BusinessFeatures.shown(phones, Feature.TALLER)); assertFalse(BusinessFeatures.shown(phones, Feature.FIADOS))
        assertTrue(BusinessFeatures.shown(phones.copy(used = setOf(Feature.FIADOS)), Feature.FIADOS))
        // La báscula de una tienda de celulares: solo si el panel la activó o ya pesa.
        assertFalse(BusinessType.scaleShown(fresh(BusinessType.PHONES), false)); assertTrue(BusinessType.scaleShown(fresh(BusinessType.PHONES), true))
    }

    @Test
    fun whatsAppSoloConLoQueAplica() {
        fun tpls(t: BusinessType, fiados: Boolean = false) = WhatsAppAuto.applying(FeatureCtx(fresh(t), fiadosOn = fiados)).toSet()
        assertEquals(setOf(WhatsAppAuto.Tpl.APPT_REMINDER, WhatsAppAuto.Tpl.APPT_BOOKED), tpls(BusinessType.SPA, fiados = true), "un spa: solo las citas")
        assertEquals(emptySet(), tpls(BusinessType.CARWASH), "el lavadero todavía no tiene plantillas")
        assertEquals(emptySet(), tpls(BusinessType.COLMADO, fiados = true))
        assertEquals(setOf(WhatsAppAuto.Tpl.REPAIR_READY), tpls(BusinessType.PHONES))
        assertEquals(setOf(WhatsAppAuto.Tpl.REPAIR_READY, WhatsAppAuto.Tpl.REMINDER, WhatsAppAuto.Tpl.LATE, WhatsAppAuto.Tpl.RECEIPT, WhatsAppAuto.Tpl.DAILY), tpls(BusinessType.PHONES, fiados = true))
        assertEquals("Recordatorios de sus citas", WhatsAppAuto.optInText(FeatureCtx(fresh(BusinessType.SPA), fiadosOn = true)))
        assertEquals(null, WhatsAppAuto.optInText(FeatureCtx(fresh(BusinessType.COLMADO))))
        assertEquals("Aviso cuando su equipo esté listo y recordatorios de cuotas y recibos", WhatsAppAuto.optInText(FeatureCtx(fresh(BusinessType.PHONES), fiadosOn = true)))
    }

    @Test
    fun miPlanSoloNombraLoDelNegocio() {
        val pro = listOf(PlanModules.SALES, PlanModules.INVENTORY, PlanModules.QUOTES, PlanModules.LABELS, PlanModules.WORKSHOP, PlanModules.IMEI, PlanModules.VARIANTS,
            PlanModules.SCALE, PlanModules.AREAS, PlanModules.ORDERS, PlanModules.HR)
        assertEquals(listOf(PlanModules.SALES, PlanModules.INVENTORY, PlanModules.LABELS, PlanModules.SCALE, PlanModules.AREAS, PlanModules.ORDERS, PlanModules.HR),
            BusinessFeatures.planIncludes(BusinessType.COLMADO, pro), "un colmado en Pro no ve taller, IMEI, variantes ni cotizaciones")
        val masajes = listOf(PlanModules.SALES, PlanModules.SPA, PlanModules.LABELS, PlanModules.AREAS, PlanModules.ORDERS, PlanModules.SCALE, PlanModules.BOOKING)
        assertEquals(listOf(PlanModules.SALES, PlanModules.SPA, PlanModules.BOOKING), BusinessFeatures.planIncludes(BusinessType.SPA, masajes))
        assertEquals(listOf(PlanModules.SALES, PlanModules.SPA, PlanModules.SCALE, PlanModules.BOOKING), BusinessFeatures.planIncludes(BusinessType.SPA, masajes, listOf(PlanModules.SCALE)),
            "lo comprado como extra sí se nombra")
    }

    @Test
    fun textosDeEjemploDelNegocio() {
        val spa = fresh(BusinessType.SPA)
        val words = listOf("IMEI", "Samsung", "liberaciones", "lavador", "Taller", "taller", "pantalla", "cuota", "fiado")
        val texts = BusinessCopy.ticketLines(spa).map { it.name } + BusinessCopy.askDetailPlaceholder(spa, true) + BusinessCopy.askPriceHint(spa) +
            BusinessCopy.debtReasonPlaceholder(spa) + BusinessCopy.jobPlaceholder(spa) + BusinessCopy.punchHelpers(spa) + BusinessCopy.giftServiceExample(spa) +
            BusinessCopy.samples(spa).let { e -> e.categories + e.products.map { it.name } + e.clients.map { it.name } + e.suppliers.map { it.first } }
        for (w in words) assertTrue(texts.none { w in it }, "\"$w\" en los textos de un spa: ${texts.filter { w in it }}")
        assertTrue(BusinessCopy.samples(spa).products.any { it.sessions > 0 }, "con paquetes de masajes")
        // Sin tipo (instalaciones de antes): los de siempre.
        assertEquals("Funda Samsung A15", BusinessCopy.ticketLines(AppSettings())[1].name)
    }

    private fun repo(name: String, type: BusinessType): Repository {
        val r = Repository(ServerLikePlatform(Files.createTempDirectory(name).toFile()))
        runBlocking {
            r.saveSettings(type.apply(r.currentSettings()).copy(businessName = "Negocio"))
            val admin = r.saveUser(null, "Ana", "1234", Roles.ADMIN, true)
            r.currentUser.value = r.db.appUserQueries.selectById(admin).executeAsOne()
        }
        return r
    }

    @Test
    fun losQueYaExistenSeAjustanUnaVezSinBorrarNada() = runBlocking {
        // Un spa que antes fue tienda de celulares: taller, IMEI, variantes y fiados encendidos; tiene órdenes de taller viejas.
        val r = repo("tipo-spa", BusinessType.SPA)
        r.saveSettings(r.currentSettings().copy(modTaller = true, modImei = true, modVariants = true, modQuotes = true, wholesaleOn = true))
        r.saveFiadoConf(Fiados.Config(), on = true)
        r.saveRepair(RepairDraft(clientName = "Laura", brand = "Samsung", model = "A15", problem = "Pantalla"))
        assertEquals(setOf(Feature.TALLER), TypeFit.used(r))
        assertEquals(listOf(Feature.IMEI, Feature.VARIANTS, Feature.FIADOS, Feature.QUOTES, Feature.WHOLESALE), TypeFit.pending(r, null))
        val off = TypeFit.run(r, null)
        assertEquals(listOf(Feature.IMEI, Feature.VARIANTS, Feature.FIADOS, Feature.QUOTES, Feature.WHOLESALE), off)
        val s = r.currentSettings()
        assertTrue(s.modTaller, "tiene órdenes de taller: lo sigue viendo")
        assertFalse(s.modImei); assertFalse(s.modVariants); assertFalse(s.modQuotes); assertFalse(s.wholesaleOn); assertFalse(r.fiadoConfNow().on)
        assertTrue(s.modSpa, "lo suyo no se toca")
        assertEquals(1, r.db.repairQueries.selectAll().executeAsList().size, "no se borró nada")
        val log = r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.userName == TypeFit.ACTOR }
        assertEquals(5, log.size, log.joinToString { it.action })
        assertTrue(log.any { it.action == "Se apagó IMEI y número de serie: no corresponde a centro de masajes o spa" }, log.joinToString { it.action })
        // Una sola vez: aunque alguien lo vuelva a encender, no se apaga otra vez.
        r.saveSettings(r.currentSettings().copy(modImei = true))
        assertTrue(TypeFit.run(r, null).isEmpty())
        assertTrue(r.currentSettings().modImei)
        // Ningún equipo la puede mandar: la aplica solo quien guarda los datos.
        assertTrue(OpRules.cloudOnly(Op.FitModulesToType(Feature.IMEI.name, BusinessType.SPA.name)))
    }

    @Test
    fun laOperacionRevisaOtraVezAlAplicarse() = runBlocking {
        val r = repo("tipo-revisa", BusinessType.CARWASH)
        r.saveSettings(r.currentSettings().copy(modTaller = true))
        // Si mientras tanto cambió el tipo (a celulares, que sí tiene taller), no se apaga ni se anota nada.
        r.saveSettings(BusinessType.PHONES.apply(r.currentSettings()))
        r.applyLocal(Op.FitModulesToType(Feature.TALLER.name, BusinessType.CARWASH.name), TypeFit.ACTOR, TypeFit.ACTOR)
        assertTrue(r.currentSettings().modTaller)
        assertTrue(r.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().none { it.userName == TypeFit.ACTOR })
        // Un extra comprado (lo dice la nube) no se apaga.
        val w = repo("tipo-extra", BusinessType.CARWASH)
        w.saveSettings(w.currentSettings().copy(modTaller = true))
        assertTrue(TypeFit.run(w, listOf(PlanModules.WORKSHOP)).isEmpty())
        assertTrue(w.currentSettings().modTaller)
        Unit
    }
}
