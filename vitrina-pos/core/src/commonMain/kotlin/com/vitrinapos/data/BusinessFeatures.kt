package com.vitrinapos.data

/**
 * Lo que puede tener un negocio, para la regla única de qué ve cada tipo ([BusinessFeatures]). [planKey]: su clave en el plan
 * ([PlanModules]) cuando se vende como módulo (o como extra desde el panel); null = no se vende aparte.
 */
enum class Feature(val planKey: String?, val title: String) {
    TALLER(PlanModules.WORKSHOP, "Taller de reparación"),
    IMEI(PlanModules.IMEI, "IMEI y número de serie"),
    VARIANTS(PlanModules.VARIANTS, "Variantes"),
    FIADOS(PlanModules.FIADOS, "Fiados de equipos"),
    QUOTES(PlanModules.QUOTES, "Cotizaciones"),
    LABELS(PlanModules.LABELS, "Etiquetas"),
    SCALE(PlanModules.SCALE, "Báscula y venta por peso"),
    MEASURE(null, "Venta por medida"),
    PACKS(null, "Venta por funda o caja"),
    SPA(PlanModules.SPA, "Centro de masajes"),
    CARWASH(PlanModules.CARWASH, "Lavadero"),
    PHARMA(PlanModules.PHARMA, "Farmacia"),
    INSURANCE(PlanModules.INSURANCE, "Seguros (ARS)"),
    DELIVERY(null, "Pedidos a domicilio"),
    ENVASES(null, "Envases retornables"),
    PROMOS(null, "Promociones"),
    RECIPES(null, "Recetas y producción"),
    LOYALTY(null, "Puntos para clientes"),
    WHOLESALE(null, "Venta al por mayor"),
    AREAS(PlanModules.AREAS, "Áreas del negocio"),
    ORDERS(PlanModules.ORDERS, "Vender y cobrar en caja"),
    BOOKINGS(PlanModules.BOOKING, "Reservas en línea"),
    MEMBERSHIPS(PlanModules.MEMBERSHIPS, "Membresías"),
    CUSTOMER_TV(PlanModules.TV, "Pantalla para clientes"),
    HR(PlanModules.HR, "Recursos Humanos y nómina"),
    BANKS(PlanModules.BANKS, "Caja y bancos"),
    PONCHADOR(PlanModules.PONCHADOR, "Ponchador"),
}

/**
 * Cómo viene cada cosa en un tipo de negocio (la tabla "Qué ve cada tipo de negocio" que aprobó el dueño):
 * [ON] lo trae encendido · [OFFERED] no sale, pero lo puede encender (en Configuración → Módulos o en su pantalla) ·
 * [HIDDEN] no lo ve nunca, salvo que lo compre como extra o ya tenga datos de eso.
 */
enum class Level { ON, OFFERED, HIDDEN }

/**
 * Lo que hace falta para saber qué ve un negocio: su configuración, si Fiados de equipos está encendido (va fuera de
 * [AppSettings]: ver [Fiados.MOD_KEY]), los extras que el panel le sumó al plan ([extras], null = sin nube), los módulos
 * de su plan con los extras ([plan], null = sin nube o sin saberlo todavía: no se mira el plan) y de qué ya tiene datos
 * ([used]: órdenes de taller, productos con IMEI, fiados, envases…).
 */
data class FeatureCtx(
    val s: AppSettings,
    val fiadosOn: Boolean = false,
    val extras: Collection<String>? = null,
    val plan: Collection<String>? = null,
    val used: Set<Feature> = emptySet(),
)

/**
 * La regla única de toda Vitrina: qué ve cada tipo de negocio. Cada pantalla (app), la nube (WhatsApp automático, crear el
 * negocio, encender módulos, ajustar los negocios que ya existen) y "Mi plan" le preguntan aquí; las tablas que había
 * repartidas ([BusinessType], [ModuleVisibility], [ExtraModules], [Fiados.rowShown], [BusinessType.scaleShown] y
 * [WhatsAppAuto.applies]) salen de esta.
 *
 * - [level]: cómo viene en el tipo (la tabla).
 * - [offered]: se le ofrece (fila en Módulos, su pantalla de ajustes o el candado): su tipo lo trae o lo ofrece, lo compró como
 *   extra o ya tiene datos de eso. Lo que su tipo no ve nunca ("—") no se le ofrece, ni con candado.
 * - [shown]: lo ve (menús, botones, textos y permisos): se le ofrece y está encendido. Lo que ya tiene datos y no se
 *   esconde aunque se apague (fiados, envases, promociones, recetas) se sigue viendo. Con [FeatureCtx.plan], además, el plan
 *   lo tiene que traer (los fiados que ya existen se siguen viendo).
 *
 * Sin tipo elegido (instalaciones de antes) todo se ofrece y decide el interruptor, como siempre.
 */
object BusinessFeatures {
    /**
     * La tabla aprobada, en un solo lugar. Una letra por tipo, en el orden de [BusinessType]: Celulares, Taller, Colmado,
     * Súper, Ferretería, Ropa, Farmacia, Masajes, Lavadero y Otro. "1" = lo trae encendido, "o" = lo puede encender,
     * "-" = no lo ve nunca.
     */
    private val TABLE: Map<Feature, String> = mapOf(
        //                         CeTaCoSuFeRoFaMaLaOt
        Feature.TALLER to       "11-------o",
        Feature.IMEI to         "11-------o",
        Feature.VARIANTS to     "1---11---o",
        Feature.FIADOS to       "oo-------o",
        Feature.QUOTES to       "11--1oo--1",
        Feature.LABELS to       "1111111--1",
        Feature.SCALE to        "--111----1",
        Feature.MEASURE to      "----1o---1",
        Feature.PACKS to        "o-111o1--1",
        Feature.SPA to          "-------1-o",
        Feature.CARWASH to      "--------1o",
        Feature.PHARMA to       "------1--o",
        Feature.INSURANCE to    "------1--o",
        Feature.DELIVERY to     "oo11oo---o",
        Feature.ENVASES to      "--11-----o",
        Feature.PROMOS to       "oo111oo--o",
        Feature.RECIPES to      "--o1-----o",
        Feature.LOYALTY to      "ooo1oooooo",
        Feature.WHOLESALE to    "ooooooo--o",
        Feature.AREAS to        "--ooo----o",
        Feature.ORDERS to       "ooooooo--o",
        Feature.BOOKINGS to     "-------11-",
        Feature.MEMBERSHIPS to  "-------11-",
        Feature.CUSTOMER_TV to  "ooooooo-1o",
        // Recursos Humanos, ponchador y bancos: según el plan, en todos.
        Feature.HR to           "1111111111",
        Feature.BANKS to        "1111111111",
        Feature.PONCHADOR to    "1111111111",
    )

    /** Lo que se esconde si el plan no lo trae (lo demás sale con candado en su pantalla, o no depende del plan). */
    private val PLAN_GATED = setOf(Feature.TALLER, Feature.IMEI, Feature.QUOTES, Feature.LABELS, Feature.FIADOS, Feature.SPA, Feature.CARWASH,
        Feature.PHARMA, Feature.INSURANCE, Feature.BOOKINGS, Feature.MEMBERSHIPS, Feature.HR, Feature.BANKS, Feature.PONCHADOR, Feature.ORDERS, Feature.AREAS)

    /** Lo que se sigue viendo aunque se apague, si ya tiene datos (lo que se usa nunca se esconde). */
    private val STICKY = setOf(Feature.FIADOS, Feature.ENVASES, Feature.PROMOS, Feature.RECIPES, Feature.SCALE, Feature.MEASURE, Feature.PACKS)

    /** Cómo viene [f] en el tipo [t] (null = sin tipo elegido: todo se ofrece y decide el interruptor). */
    fun level(t: BusinessType?, f: Feature): Level {
        if (t == null) return Level.OFFERED
        return when (TABLE.getValue(f)[t.ordinal]) {
            '1' -> Level.ON
            'o' -> Level.OFFERED
            else -> Level.HIDDEN
        }
    }

    fun level(s: AppSettings, f: Feature): Level = level(BusinessType.of(s.businessType), f)

    /** Si el tipo lo trae encendido de entrada (al crear el negocio o al elegir el tipo). */
    fun typeOn(t: BusinessType, f: Feature): Boolean = level(t, f) == Level.ON

    /** Si al tipo le corresponde (lo trae o lo puede encender). Sin tipo, todo. */
    fun typeOffers(t: BusinessType?, f: Feature): Boolean = level(t, f) != Level.HIDDEN

    /** Si el panel se lo sumó al plan como módulo extra. */
    fun extra(ctx: FeatureCtx, f: Feature): Boolean = f.planKey != null && ctx.extras?.contains(f.planKey) == true

    /**
     * El interruptor. Lo que no tiene uno propio: la báscula y vender por medida o por funda están encendidos donde el tipo los
     * trae (o comprados como extra); donde solo se pueden encender ("◯"), se encienden al usarlos (al elegir ese modo en la ficha
     * de un producto: ver [STICKY]). La pantalla para clientes, al ponerla (su enlace) o con el lavadero (la de turnos).
     * Recursos Humanos, ponchador y bancos: los decide el plan.
     */
    fun isOn(ctx: FeatureCtx, f: Feature): Boolean {
        val s = ctx.s
        return when (f) {
            Feature.TALLER -> s.modTaller
            Feature.IMEI -> s.modImei
            Feature.VARIANTS -> s.modVariants
            Feature.FIADOS -> ctx.fiadosOn
            Feature.QUOTES -> s.modQuotes
            Feature.LABELS -> s.modLabels
            Feature.SPA -> s.modSpa
            Feature.CARWASH -> s.modCarwash
            Feature.PHARMA -> s.modPharma
            Feature.INSURANCE -> s.modInsurance
            Feature.DELIVERY -> s.modDelivery
            Feature.ENVASES -> s.modEnvases
            Feature.PROMOS -> s.modPromos
            Feature.RECIPES -> s.modRecipes
            Feature.LOYALTY -> Loyalty.of(s).on
            Feature.WHOLESALE -> s.wholesaleOn
            Feature.AREAS -> s.areasOn
            Feature.ORDERS -> s.ordersOn
            Feature.BOOKINGS -> s.modSpa || s.modCarwash
            Feature.MEMBERSHIPS -> s.modSpa || s.modCarwash
            Feature.SCALE, Feature.MEASURE, Feature.PACKS -> level(s, f) != Level.OFFERED || BusinessType.of(s.businessType) == null
            Feature.CUSTOMER_TV -> s.tvCode.isNotBlank() || s.modCarwash
            Feature.HR, Feature.BANKS, Feature.PONCHADOR -> true
        }
    }

    /** Se le ofrece: su tipo lo trae o lo puede encender, lo compró como extra o ya tiene datos de eso. */
    fun offered(ctx: FeatureCtx, f: Feature): Boolean = level(ctx.s, f) != Level.HIDDEN || extra(ctx, f) || f in ctx.used

    /** Lo ve: se le ofrece y está encendido (o ya tiene datos de lo que no se esconde) y, con plan, el plan lo trae. */
    fun shown(ctx: FeatureCtx, f: Feature): Boolean {
        if (!offered(ctx, f)) return false
        val used = f in ctx.used
        if (!(isOn(ctx, f) || (used && f in STICKY))) return false
        val plan = ctx.plan ?: return true
        if (f !in PLAN_GATED || f.planKey == null) return true
        return f.planKey in plan || (f == Feature.FIADOS && used)
    }

    /** Lo que el tipo trae encendido, en la configuración (lo que [BusinessType.apply] guarda). */
    fun applyType(t: BusinessType, s: AppSettings): AppSettings = s.copy(
        businessType = t.name, modTaller = typeOn(t, Feature.TALLER), modImei = typeOn(t, Feature.IMEI), modVariants = typeOn(t, Feature.VARIANTS),
        modQuotes = typeOn(t, Feature.QUOTES), modLabels = typeOn(t, Feature.LABELS), modSpa = typeOn(t, Feature.SPA), modCarwash = typeOn(t, Feature.CARWASH),
        modInsurance = typeOn(t, Feature.INSURANCE), modPharma = typeOn(t, Feature.PHARMA), modDelivery = typeOn(t, Feature.DELIVERY),
        modEnvases = typeOn(t, Feature.ENVASES), modPromos = typeOn(t, Feature.PROMOS), modRecipes = typeOn(t, Feature.RECIPES), extraModsSet = true,
    )

    /**
     * "Mi plan → Incluye" (y el registro, "Mi cuenta"): de los módulos del plan, solo los que le corresponden a su tipo de negocio
     * (los que su tipo no ve nunca no se nombran) y los que compró como extra. Lo que no es de un tipo (ventas, inventario,
     * facturación…) sale siempre. En el orden en que vienen.
     */
    fun planIncludes(type: BusinessType?, modules: Collection<String>, extras: Collection<String> = emptyList()): List<String> =
        modules.filter { key ->
            val f = Feature.entries.firstOrNull { it.planKey == key } ?: return@filter true
            key in extras || typeOffers(type, f)
        }

    /** Las cosas de su tipo que no le corresponden y están encendidas sin datos ni extra: las que se apagan una vez (ver [TypeFit]). */
    fun leftovers(ctx: FeatureCtx): List<Feature> = FIT.filter { f ->
        level(ctx.s, f) == Level.HIDDEN && isOn(ctx, f) && !extra(ctx, f) && f !in ctx.used
    }

    /**
     * Lo que se apaga en los negocios que ya existen si no les corresponde (con su clave en la configuración). Los módulos
     * propios del negocio (masajes, lavadero, farmacia) no: esos los pone el plan.
     */
    val FIT: List<Feature> = listOf(Feature.TALLER, Feature.IMEI, Feature.VARIANTS, Feature.FIADOS, Feature.QUOTES, Feature.LABELS,
        Feature.DELIVERY, Feature.ENVASES, Feature.PROMOS, Feature.RECIPES, Feature.WHOLESALE, Feature.AREAS, Feature.ORDERS)

    /** La clave en la configuración del interruptor que se apaga ([FIT]). */
    fun settingKey(f: Feature): String? = when (f) {
        Feature.TALLER -> "modTaller"
        Feature.IMEI -> "modImei"
        Feature.VARIANTS -> "modVariants"
        Feature.FIADOS -> Fiados.MOD_KEY
        Feature.QUOTES -> "modQuotes"
        Feature.LABELS -> "modLabels"
        Feature.DELIVERY -> "modDelivery"
        Feature.ENVASES -> "modEnvases"
        Feature.PROMOS -> "modPromos"
        Feature.RECIPES -> "modRecipes"
        Feature.WHOLESALE -> "wholesaleOn"
        Feature.AREAS -> "areasOn"
        Feature.ORDERS -> "ordersOn"
        else -> null
    }
}
