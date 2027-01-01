package com.vitrinapos.server

import com.vitrinapos.net.*
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Permission
import com.vitrinapos.data.Permissions
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PurchaseLine
import com.vitrinapos.data.Roles
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Crypto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ServerTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var mailer: LogMailer
    private val adminToken = "admin-" + Secure.token(16)

    /** Cada prueba con su propia base de PostgreSQL, vacía. */
    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        mailer = LogMailer()
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer)
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private val json = Json(Op.json) { explicitNulls = false }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private suspend fun HttpClient.op(op: Op, token: String, user: String?, opId: String = Secure.token(8)) =
        postJson("/v1/operaciones", OpRequest(opId, op), token, user)

    private suspend fun HttpClient.signup(email: String = "dueno@mitienda.com"): DeviceCredentials =
        postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", "Mi Tienda", "PHONES", "1234", "Caja 1", "Android")).body()

    private suspend fun HttpClient.deviceToken(c: DeviceCredentials): TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()

    private suspend fun HttpClient.userToken(token: String, userId: Long, pin: String): HttpResponse = postJson("/v1/sesion/usuario", UserLoginRequest(userId, pin), token)

    @Test
    fun cuentaEquiposYPin() = testApplication {
        val c = api()
        // Validaciones del alta.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/cuentas", SignupRequest("x@y.com", "corta", "A", "B", "", "1234")).status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/cuentas", SignupRequest("no-es-correo", "Mostrador2026", "A", "B", "", "1234")).status)
        val creds = c.signup()
        assertEquals(HttpStatusCode.Conflict, c.postJson("/v1/cuentas", SignupRequest("DUENO@mitienda.com", "Mostrador2026", "Otro", "Otra", "", "1111")).status)

        // El equipo pide su ficha; con una llave equivocada, no.
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/sesion/ficha", TokenRequest(creds.deviceId, "mala")).status)
        val t = c.deviceToken(creds)
        assertEquals("pro", t.entitlements.plan)
        assertEquals("TRIAL", t.entitlements.state)
        assertTrue("taller" in t.entitlements.modules && "facturacion" in t.entitlements.modules)

        // El negocio nació con su administrador; sin PIN no se opera.
        assertEquals(HttpStatusCode.Unauthorized, c.op(Op.OpenCash(10000, "", ""), t.token, null).status)
        val admin = server.tenants.repo(creds.businessId).db.appUserQueries.selectAll().executeAsList().single()
        assertEquals(Roles.ADMIN, admin.role)
        assertEquals(HttpStatusCode.Unauthorized, c.userToken(t.token, admin.id, "9999").status)
        val ut: UserTokenResponse = c.userToken(t.token, admin.id, "1234").body()
        assertEquals("Bladimir", ut.userName)

        // Con la sesión del usuario: abre la caja y vende; los datos llegan por los cambios.
        assertEquals(HttpStatusCode.OK, c.op(Op.OpenCash(100000, "otro-equipo", "Alguien"), t.token, ut.token).status)
        val prod = c.op(Op.SaveProduct(ProductDraft(null, "Cargador", "", null, null, 30000, 85000, 5.0, 1.0, "und", true, true, null, ""), ""), t.token, ut.token)
            .body<ApiResponse>().result.jsonPrimitive.long
        val p = server.tenants.repo(creds.businessId).db.productQueries.selectById(prod).executeAsOne()
        val sale = Op.RecordSale(listOf(CartLine.of(p, 2.0)), null, "Consumidor final", 0, PaymentMethods.CASH, 200000, null, "x", 999, "Falso", System.currentTimeMillis())
        val opId = "venta-1"
        val r1 = c.op(sale, t.token, ut.token, opId).body<ApiResponse>()
        val r2 = c.op(sale, t.token, ut.token, opId).body<ApiResponse>()
        assertEquals(r1.result, r2.result) // reenviada (sin red): no se duplica
        val repo = server.tenants.repo(creds.businessId)
        assertEquals(1, repo.db.saleQueries.selectRecent(10).executeAsList().size)
        val saved = repo.db.saleQueries.selectRecent(10).executeAsList().single()
        assertEquals("Bladimir", saved.userName)       // el usuario verificado, no el que dijo el equipo
        assertEquals(creds.deviceId, saved.deviceId)
        assertEquals(3.0, repo.db.productQueries.selectById(prod).executeAsOne().stock)
        val ch = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${t.token}") }.body<ApiResponse>()
        assertTrue(ch.changes.any { it.t == "sale" } && ch.changes.any { it.t == "product" })
        assertEquals(t.epoch, ch.epoch)
        // La actividad la firma el servidor con el usuario y el equipo verificados.
        assertTrue(repo.activity(0, Long.MAX_VALUE).any { it.action == "Abrió la caja" && it.userName == "Bladimir" && it.device == "Caja 1" })
    }

    @Test
    fun permisosYModulosDelPlan() = testApplication {
        val c = api()
        val creds = c.signup()
        val t = c.deviceToken(creds)
        val repo = server.tenants.repo(creds.businessId)
        val adminId = repo.db.appUserQueries.selectAll().executeAsList().single().id
        val ut: UserTokenResponse = c.userToken(t.token, adminId, "1234").body()
        // El administrador crea un vendedor.
        val sellerId = c.op(Op.SaveUser(null, "Pedro", Crypto.pinHash("5678"), Roles.SELLER, true), t.token, ut.token).body<ApiResponse>().result.jsonPrimitive.long
        val st: UserTokenResponse = c.userToken(t.token, sellerId, "5678").body()
        // El vendedor no puede anular ni cambiar permisos ni la configuración.
        val void = c.op(Op.VoidSale(1, ""), t.token, st.token)
        assertEquals(HttpStatusCode.Forbidden, void.status)
        assertTrue(void.bodyAsText().contains("Anular ventas"))
        assertEquals(HttpStatusCode.Forbidden, c.op(Op.SetUserPermissions(sellerId, Permissions.encode(Permission.entries.toSet())), t.token, st.token).status)
        assertEquals(HttpStatusCode.Forbidden, c.op(Op.SaveSettings(mapOf("maxDiscountPct" to "100")), t.token, st.token).status)
        // Pero sí puede cambiar su propio PIN.
        assertEquals(HttpStatusCode.OK, c.op(Op.SaveUser(sellerId, "Pedro", Crypto.pinHash("2468"), Roles.SELLER, true), t.token, st.token).status)

        // Un plan sin inventario ni taller, y un solo equipo (desde la 1.87 Esencial trae inventario: se usa uno hecho en el panel).
        server.control.createPlan("solo-ventas", "Solo ventas")
        c.postJson("/admin/v1/negocios/${creds.businessId}/plan", PlanChange("solo-ventas"), adminToken)
        val buy = c.op(Op.SavePurchase(null, "", "", "", 0, listOf(PurchaseLine(1, 1.0, 100)), 0, "Contado", "", ""), t.token, ut.token)
        assertEquals(HttpStatusCode.Forbidden, buy.status)
        assertTrue(buy.bodyAsText().contains("módulo de Inventario"))
        val second = c.postJson("/v1/sesion/equipo", LoginRequest("dueno@mitienda.com", "Mostrador2026", "Caja 2"))
        assertEquals(HttpStatusCode.Forbidden, second.status)
        assertTrue(second.bodyAsText().contains("1 equipo"))
        // Un módulo suelto lo habilita.
        c.postJson("/admin/v1/negocios/${creds.businessId}/modulos", ModuleChange("inventario", true, 50000), adminToken)
        assertTrue("inventario" in c.deviceToken(creds).entitlements.modules)

        // Plan vencido: solo lectura.
        server.control.tx { it.u("UPDATE suscripcion SET prueba_hasta = now() - interval '30 days', pagado_hasta = NULL WHERE negocio_id = ?", creds.businessId) }
        val ro = c.op(Op.OpenCash(0, "", ""), t.token, ut.token)
        assertEquals(HttpStatusCode.PaymentRequired, ro.status)
        assertTrue(ro.bodyAsText().contains("venció"))
        // Al registrar el pago, vuelve a funcionar.
        c.postJson("/admin/v1/negocios/${creds.businessId}/pagado", PaidUntil(System.currentTimeMillis() + 30L * 86_400_000), adminToken)
        assertEquals(HttpStatusCode.OK, c.op(Op.OpenCash(0, "", ""), t.token, ut.token).status)
    }

    /** La copia del certificado para firmar sin internet solo sale con el PIN de quien maneja la facturación. */
    @Test
    fun copiaDelCertificadoPidePin() = testApplication {
        val c = api()
        val creds = c.signup("cert@tienda.com")
        val t = c.deviceToken(creds)
        val repo = server.tenants.repo(creds.businessId)
        repo.applyLocal(Op.SaveSettings(mapOf("fiscalCertOnClients" to "true")), "Prueba", "Prueba")
        val sinPin = c.get("/v1/fiscal/certificado/copia") { header("Authorization", "Bearer ${t.token}") }
        assertEquals(HttpStatusCode.Forbidden, sinPin.status)
        assertTrue(sinPin.bodyAsText().contains("PIN"), sinPin.bodyAsText())
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        val ut: UserTokenResponse = c.userToken(t.token, admin.id, "1234").body()
        // Con el PIN del administrador pasa (aquí no hay certificado cargado: responde que no lo tiene).
        val conPin = c.get("/v1/fiscal/certificado/copia") { header("Authorization", "Bearer ${t.token}"); header("X-Usuario", ut.token) }
        assertEquals(HttpStatusCode.NotFound, conPin.status, conPin.bodyAsText())
    }

    /** Plan Farmacia: trae medicamentos y seguros; sin él el servidor no los deja usar; una farmacia en otro plan los recibe como extra. */
    @Test
    fun planFarmacia() = testApplication {
        val c = api()
        val offer = c.get("/v1/planes").body<PublicPlans>()
        val f = offer.plans.first { it.id == "farmacia" }
        assertTrue("farmacia" in f.modules && "seguros" in f.modules && "pedido" in f.modules && f.recommended)
        assertTrue(offer.plans.filter { it.kind != "PHARMACY" }.none { "farmacia" in it.modules || "seguros" in it.modules })
        // Farmacia Básica: sin seguros ni pedido sugerido; Pro: con facturación electrónica.
        val basic = offer.plans.first { it.id == "farmacia-basica" }
        assertTrue("farmacia" in basic.modules && "seguros" !in basic.modules && "pedido" !in basic.modules)
        assertTrue("facturacion" in offer.plans.first { it.id == "farmacia-pro" }.modules && "facturacion" !in f.modules)

        // Una tienda en plan Negocio: aseguradoras y lotes, rechazados.
        val shop = c.postJson("/v1/cuentas", SignupRequest("tienda@colmado.com", "Mostrador2026", "Ana", "Colmado Ana", "COLMADO", "1234", "Caja", "Android", plan = "negocio")).body<DeviceCredentials>()
        val t = c.deviceToken(shop)
        val admin = server.tenants.repo(shop.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val ut: UserTokenResponse = c.userToken(t.token, admin.id, "1234").body()
        val ins = c.op(Op.SaveInsurer(null, "ARS Humano", "", 80, 30), t.token, ut.token)
        assertEquals(HttpStatusCode.Forbidden, ins.status)
        assertTrue(ins.bodyAsText().contains("Seguros (ARS)"))
        assertEquals(HttpStatusCode.Forbidden, c.op(Op.SaveLot(null, 1, "L1", System.currentTimeMillis(), 1.0), t.token, ut.token).status)

        // Una farmacia con el plan Farmacia: llega con los dos módulos encendidos y puede registrar su ARS.
        val ph = c.postJson("/v1/cuentas", SignupRequest("farmacia@angeles.com", "Mostrador2026", "Luis", "Farmacia Los Ángeles", "PHARMACY", "1234", "Caja", "Android", plan = "farmacia")).body<DeviceCredentials>()
        val pt = c.deviceToken(ph)
        assertTrue("farmacia" in pt.entitlements.modules && "seguros" in pt.entitlements.modules)
        val st = server.tenants.repo(ph.businessId).settings.value
        assertTrue(st.modPharma && st.modInsurance)
        val padmin = server.tenants.repo(ph.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val put: UserTokenResponse = c.userToken(pt.token, padmin.id, "1234").body()
        assertEquals(HttpStatusCode.OK, c.op(Op.SaveInsurer(null, "ARS Humano", "", 80, 30), pt.token, put.token).status)

        // Una farmacia no puede registrarse con un plan general ni de otro tipo; sin elegir, entra al recomendado de farmacia.
        val wrong = c.postJson("/v1/cuentas", SignupRequest("farmacia@sanrafael.com", "Mostrador2026", "Rosa", "Farmacia San Rafael", "PHARMACY", "1234", "Caja", "Android", plan = "negocio"))
        assertEquals(HttpStatusCode.BadRequest, wrong.status)
        assertTrue(wrong.bodyAsText().contains("no es para farmacia"))
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/cuentas", SignupRequest("farmacia@sanrafael.com", "Mostrador2026", "Rosa", "Farmacia San Rafael", "PHARMACY", "1234", plan = "lavadero")).status)
        val ph2 = c.postJson("/v1/cuentas", SignupRequest("farmacia@sanrafael.com", "Mostrador2026", "Rosa", "Farmacia San Rafael", "PHARMACY", "1234", "Caja", "Android")).body<DeviceCredentials>()
        assertEquals("farmacia", server.control.subscription(ph2.businessId)!!.planId)
        assertTrue(server.control.extraModules(ph2.businessId).isEmpty())

        // Quien ya los tenía encendidos antes del plan los conserva (una sola vez, al arrancar).
        server.tenants.use(shop.businessId) { it.applyLocal(Op.SaveSettings(mapOf("modPharma" to "true")), "Prueba", "Prueba") }
        server.control.setSetting("migrado.farmacia", "0")
        server.grandfatherPharmacy()
        assertTrue("farmacia" in server.entitlements(shop.businessId).modules)
        assertTrue("seguros" !in server.entitlements(shop.businessId).modules)
    }

    /** Planes al crear la cuenta: se ofrecen los públicos, el negocio llega con el plan elegido y Centro de masajes se vende aparte. */
    @Test
    fun planesAlCrearCuentaYMasajesAparte() = testApplication {
        val c = api()
        val offer = c.get("/v1/planes").body<PublicPlans>()
        assertEquals(14, offer.trialDays)
        assertEquals(listOf("esencial", "negocio", "pro", "farmacia-basica", "farmacia", "farmacia-pro", "masajes-basico", "spa", "masajes-pro",
            "lavadero-basico", "lavadero", "lavadero-pro"), offer.plans.map { it.id })
        // Cada tipo de negocio tiene sus 3 planes y uno recomendado.
        for (k in listOf("PHARMACY", "CARWASH", "SPA")) {
            assertEquals(3, offer.plans.count { it.kind == k })
            assertEquals(1, offer.plans.count { it.kind == k && it.recommended })
        }
        // El plan Lavadero se ofrece con su módulo y el mismo precio del Centro de masajes.
        val lav = offer.plans.first { it.id == "lavadero" }
        val spaPlan = offer.plans.first { it.id == "spa" }
        assertTrue("carwash" in lav.modules)
        assertEquals(spaPlan.monthly to spaPlan.yearly, lav.monthly to lav.yearly)
        // Centro de masajes es un plan propio; ya no viene en los demás (se vende aparte).
        assertTrue("spa" in offer.plans.first { it.id == "spa" }.modules)
        assertTrue(offer.plans.filter { it.kind != "SPA" }.none { "spa" in it.modules })
        assertTrue(offer.plans.all { it.description.isNotBlank() })

        // El cliente elige el plan al crear la cuenta: un centro de masajes llega con su plan y el módulo encendido.
        val spa = c.postJson("/v1/cuentas", SignupRequest("spa@armonia.com", "Mostrador2026", "Laura", "Spa Armonía", "SPA", "1234", "Caja", "Android", plan = "spa", period = "anual")).body<DeviceCredentials>()
        assertEquals("anual", server.control.subscription(spa.businessId)!!.period)
        val t = c.deviceToken(spa)
        assertEquals("spa", t.entitlements.plan)
        assertTrue("spa" in t.entitlements.modules)
        assertTrue(server.tenants.repo(spa.businessId).settings.value.modSpa)
        // Un plan que no existe u oculto no se puede elegir.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/cuentas", SignupRequest("x@otro.com", "Mostrador2026", "A", "B", "COLMADO", "1234", plan = "nada")).status)

        // Una tienda en plan Negocio no tiene masajes; el administrador se lo vende aparte y le aparece encendido.
        val shop = c.postJson("/v1/cuentas", SignupRequest("tienda@ropa.com", "Mostrador2026", "Ana", "Boutique", "CLOTHES", "1234", "Caja", "Windows", plan = "negocio")).body<DeviceCredentials>()
        assertTrue("spa" !in c.deviceToken(shop).entitlements.modules)
        assertTrue(!server.tenants.repo(shop.businessId).settings.value.modSpa)
        c.postJson("/admin/v1/negocios/${shop.businessId}/modulos", ModuleChange("spa", true, 150000), adminToken)
        assertTrue("spa" in server.entitlements(shop.businessId).modules)
        assertTrue(server.tenants.repo(shop.businessId).settings.value.modSpa, "al venderlo, se enciende en la app")
        val row = c.get("/admin/v1/negocios") { header("Authorization", "Bearer $adminToken") }.body<List<AdminBusiness>>().first { it.id == shop.businessId }
        assertEquals(150000L, row.extraPrices["spa"])

        // Panel: plan nuevo (oculto al principio), se le pone descripción y se ofrece.
        val plans = c.postJson("/admin/v1/planes", NewPlan("Taller Plus"), adminToken).body<List<PlanInfo>>()
        val np = plans.first { it.name == "Taller Plus" }
        assertEquals("taller-plus", np.id); assertTrue(!np.public)
        assertTrue(c.get("/v1/planes").body<PublicPlans>().plans.none { it.id == np.id })
        c.postJson("/admin/v1/planes/${np.id}/datos", PlanData("Taller Plus", "Para talleres con varias cajas", true), adminToken)
        assertTrue(c.get("/v1/planes").body<PublicPlans>().plans.any { it.id == np.id && it.description == "Para talleres con varias cajas" })
        // Ocultar un plan no le quita nada a quien ya lo tiene.
        c.postJson("/admin/v1/planes/spa/datos", PlanData("Centro de masajes", "", false), adminToken)
        assertTrue(c.get("/v1/planes").body<PublicPlans>().plans.none { it.id == "spa" })
        assertTrue("spa" in server.entitlements(spa.businessId).modules)
    }

    /** 2.7g: avisos por correo (sin repetir y con «resuelto»), errores de la app agrupados y cuota de fotos del plan. */
    @Test
    fun vigilanciaErroresYCuotaDeFotos() = testApplication {
        val c = api()
        suspend fun admin(path: String) = c.get("/admin/v1$path") { header("Authorization", "Bearer $adminToken") }
        // Correo de las alertas desde el panel; uno mal escrito no se guarda.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/admin/v1/vigilancia/correo", AlertEmail("no-es-correo"), adminToken).status)
        c.postJson("/admin/v1/vigilancia/correo", AlertEmail("Dueno@Vitrina.com"), adminToken)
        assertEquals("dueno@vitrina.com", admin("/vigilancia").body<Vigilance>().email)
        assertEquals("dueno@vitrina.com", java.io.File(server.config.dataDir, "vigia.correo").readText())

        // El disco "lleno": se abre un aviso y llega un correo; revisar otra vez no lo repite.
        val m = server.monitor
        m.diskLimit = 0.0
        m.check(); m.check()
        val disk = mailer.sent.filter { it.second.contains("disco") }
        assertEquals(1, disk.size, "un solo correo por el mismo problema")
        assertEquals("dueno@vitrina.com", disk.single().first)
        assertTrue(m.vigilance().alerts.any { it.kind == "disco" && it.resolvedAt == null })
        assertEquals(listOf("disco"), m.last.problems)
        // Se arregla: se cierra y se avisa.
        m.diskLimit = 1.1
        m.check()
        assertTrue(m.vigilance().alerts.single { it.kind == "disco" }.resolvedAt != null)
        assertTrue(mailer.sent.any { it.second.startsWith("Vitrina POS · Resuelto") })
        // Un aviso apagado se anota pero no se envía.
        c.postJson("/admin/v1/vigilancia/avisos", AlertKind("disco", false), adminToken)
        m.diskLimit = 0.0; val before = mailer.sent.size; m.check()
        assertEquals(before, mailer.sent.size)
        assertTrue(m.vigilance().alerts.first { it.kind == "disco" }.let { !it.sent && it.resolvedAt == null })
        m.diskLimit = 1.1; m.check()

        // Errores de la app: el mismo tipo en el mismo lugar se junta, de varios equipos.
        val creds = c.signup("errores@tienda.com")
        val token = c.deviceToken(creds).token
        fun err(msg: String, where: String) = AppErrorReport("IndexOutOfBoundsException: $msg", where, "Pos", "java.lang.IndexOutOfBoundsException\n\tat ...", "1.34.0", "Android", "Samsung A14", System.currentTimeMillis())
        c.postJson("/v1/errores", listOf(err("Index 12", "PosScreens.kt:612"), err("Index 3", "PosScreens.kt:612"), err("x", "Printer.kt:88")), token)
        val groups = admin("/errores").body<List<AppErrorGroup>>()
        assertEquals(2, groups.size)
        val pos = groups.single { it.where == "PosScreens.kt:612" }
        assertEquals(2, pos.count); assertEquals(listOf("Mi Tienda"), pos.businesses)
        assertEquals("Samsung A14", admin("/errores/${pos.fingerprint}").body<AppErrorGroup>().models.single())
        // Resuelto: sale de la lista; si vuelve a pasar, regresa.
        c.postJson("/admin/v1/errores/${pos.fingerprint}/resolver", Message(), adminToken)
        assertEquals(1, admin("/errores").body<List<AppErrorGroup>>().size)
        assertEquals(1, admin("/errores?resueltos=1").body<List<AppErrorGroup>>().size)
        Thread.sleep(20)
        c.postJson("/v1/errores", listOf(err("Index 5", "PosScreens.kt:612")), token)
        assertEquals(2, admin("/errores").body<List<AppErrorGroup>>().size)

        // Cuota de fotos: con 1 MB en el plan, una foto de 2 MB no entra.
        c.postJson("/admin/v1/planes/pro/limites", PlanLimits(10, 0, 0, maxPhotosMb = 1), adminToken)
        // Fotos de verdad (empiezan como un JPEG): desde la fase 1 de seguridad se mira el contenido.
        val big = ByteArray(2 * 1024 * 1024).also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() }
        val put = c.put("/v1/fotos/grande.jpg") { header("Authorization", "Bearer $token"); setBody(big) }
        assertEquals(HttpStatusCode.PayloadTooLarge, put.status)
        assertTrue(put.bodyAsText().contains("1 MB de fotos"))
        val small = c.put("/v1/fotos/chica.jpg") { header("Authorization", "Bearer $token"); setBody(ByteArray(300_000).also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() }) }
        assertEquals(HttpStatusCode.OK, small.status)
        assertEquals(300_000L, admin("/negocios").body<List<AdminBusiness>>().single { it.id == creds.businessId }.photosBytes)
    }

    /** 2.8: precios, pagar por transferencia con comprobante, aprobar (extiende el plan y manda el recibo), rechazar y avisos de vencimiento. */
    @Test
    fun cobroDelServicio() = testApplication {
        val c = api()
        suspend fun admin(path: String) = c.get("/admin/v1$path") { header("Authorization", "Bearer $adminToken") }
        // Precios de lanzamiento y facturación electrónica en Negocio.
        val plans = admin("/planes").body<List<PlanInfo>>().associateBy { it.id }
        assertEquals(99000L, plans["esencial"]!!.monthly); assertEquals(349000L, plans["pro"]!!.monthly); assertEquals(3490000L, plans["pro"]!!.yearly)
        assertTrue("facturacion" in plans["negocio"]!!.modules)

        val creds = c.signup("paga@tienda.com")   // plan Pro de prueba (14 días)
        val token = c.deviceToken(creds).token
        val adminUser = server.tenants.repo(creds.businessId).db.appUserQueries.selectAll().executeAsList().first()
        val user = c.userToken(token, adminUser.id, "1234").body<UserTokenResponse>().token
        suspend fun cobro() = c.get("/v1/cobro") { header("Authorization", "Bearer $token"); header("X-Usuario", user) }.body<BillingView>()
        // Sin cuentas no hay transferencia.
        assertTrue(cobro().methods.isEmpty())
        c.postJson("/admin/v1/cobros/ajustes", BillingSettings("Banco Popular · Ahorros · 812-345678-9", 5, true), adminToken)
        c.postJson("/admin/v1/vigilancia/correo", AlertEmail("dueno@vitrina.com"), adminToken)
        // Un extra de RD$ 500 al mes: entra en el total (el año, con 2 meses gratis).
        c.postJson("/admin/v1/negocios/${creds.businessId}/modulos", ModuleChange("spa", true, 50000), adminToken)
        val view = cobro()
        assertEquals(listOf("transferencia"), view.methods)
        assertEquals(349000L + 50000L, view.monthly)
        assertEquals((349000L + 50000L) * 3, view.options.single { it.months == 3 }.amount)
        assertEquals(3490000L + 50000L * 10, view.options.single { it.months == 12 }.amount)
        val trialEnd = server.control.subscription(creds.businessId)!!.trialUntil!!
        assertTrue(view.options.single { it.months == 1 }.until > trialEnd, "pagar en la prueba suma después de la prueba")

        // Transferencia con comprobante: queda pendiente y se te avisa.
        val photo = java.util.Base64.getEncoder().encodeToString(ByteArray(5_000) { it.toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })
        val p = c.postJson("/v1/cobro/transferencia", TransferRequest(1, "458812", photo), token, user).body<PaymentInfo>()
        assertEquals("pendiente", p.state); assertEquals(399000L, p.amount)
        assertTrue(mailer.sent.any { it.first == "dueno@vitrina.com" && it.second.contains("Comprobante por revisar") })
        val bill = admin("/cobros").body<AdminBilling>()
        assertEquals(listOf(p.id), bill.pending.map { it.id })
        assertEquals(5_000, admin("/cobros/${p.id}/comprobante").body<ByteArray>().size)

        // Aprobar: el plan queda pagado un mes después de la prueba y al dueño le llega el recibo. Aprobar dos veces no suma dos veces.
        c.postJson("/admin/v1/cobros/${p.id}/aprobar", Message(), adminToken)
        c.postJson("/admin/v1/cobros/${p.id}/aprobar", Message(), adminToken)
        val paid = server.control.subscription(creds.businessId)!!.paidUntil!!
        assertTrue(paid in trialEnd + 27L * 86_400_000..trialEnd + 32L * 86_400_000, "un mes después de la prueba")
        assertEquals(1, mailer.sent.count { it.first == "paga@tienda.com" && it.second.contains("Recibo") })
        assertEquals("ACTIVE", c.deviceToken(creds).entitlements.state.let { if (it == "TRIAL") "ACTIVE" else it })
        // Rechazar otro: el plan no cambia y al dueño se le explica.
        val p2 = c.postJson("/v1/cobro/transferencia", TransferRequest(3, "", photo), token, user).body<PaymentInfo>()
        c.postJson("/admin/v1/cobros/${p2.id}/rechazar", Message(message = "No encontramos la transferencia"), adminToken)
        assertEquals(paid, server.control.subscription(creds.businessId)!!.paidUntil)
        assertTrue(mailer.sent.any { it.first == "paga@tienda.com" && it.third.contains("No encontramos la transferencia") })
        assertEquals(listOf("rechazado", "aprobado"), cobro().payments.map { it.state })

        // Avisos de vencimiento: 7 días antes, una sola vez.
        val now = paid - 6L * 86_400_000
        val before = mailer.sent.size
        assertTrue(server.billing.sendReminders(now) >= 1)
        assertEquals(0, server.billing.sendReminders(now))
        assertTrue(mailer.sent.drop(before).any { it.first == "paga@tienda.com" && it.second.contains("vence en") })
    }

    @Test
    fun contrasenaPanelYEquipos() = testApplication {
        val c = api()
        val creds = c.signup()
        // Una sesión del dueño abierta antes de recuperar la contraseña (como la de un ladrón que la sabía).
        val before = c.postJson("/v1/sesion/dueno", OwnerLoginRequest("dueno@mitienda.com", "Mostrador2026")).body<OwnerTokenResponse>()
        assertEquals(HttpStatusCode.OK, c.get("/v1/equipos") { header("Authorization", "Bearer ${before.token}") }.status)
        // Recuperar la contraseña con el código del correo.
        c.postJson("/v1/contrasena/olvide", ForgotRequest("dueno@mitienda.com"))
        val code = Regex("\\d{6}").find(mailer.sent.last().second)!!.value
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/contrasena/restablecer", ResetRequest("dueno@mitienda.com", "000000", "Nueva2026ya")).status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/contrasena/restablecer", ResetRequest("dueno@mitienda.com", code, "Nueva2026ya")).status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/contrasena/restablecer", ResetRequest("dueno@mitienda.com", code, "Otra2026xyz")).status) // ya se usó
        // La sesión de antes ya no vale: la contraseña cambió.
        assertEquals(HttpStatusCode.Unauthorized, c.get("/v1/equipos") { header("Authorization", "Bearer ${before.token}") }.status)
        // Pedir un código para un correo que no existe responde igual (no revela cuentas).
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/contrasena/olvide", ForgotRequest("nadie@x.com")).status)

        // Panel administrativo: sin la ficha, nada.
        assertEquals(HttpStatusCode.Unauthorized, c.get("/admin/v1/negocios").status)
        val list = c.get("/admin/v1/negocios") { header("Authorization", "Bearer $adminToken") }.body<List<AdminBusiness>>()
        assertEquals("dueno@mitienda.com", list.single().email)
        // Contraseña temporal desde el panel: al entrar, pide cambiarla.
        val temp = c.postJson("/admin/v1/cuentas/${list.single().accountId}/restablecer", Message(), adminToken).body<TempPassword>()
        val dev2 = c.postJson("/v1/sesion/equipo", LoginRequest("dueno@mitienda.com", temp.temporaryPassword, "Caja 2")).body<DeviceCredentials>()
        assertTrue(dev2.mustChangePassword)

        // Bloqueo tras 5 intentos fallidos.
        repeat(5) { c.postJson("/v1/sesion/dueno", OwnerLoginRequest("dueno@mitienda.com", "mala-$it")) }
        assertEquals(HttpStatusCode.Locked, c.postJson("/v1/sesion/dueno", OwnerLoginRequest("dueno@mitienda.com", temp.temporaryPassword)).status)

        // El dueño quita un equipo: ya no consigue ficha.
        server.control.loginOk(list.single().accountId)
        val owner = c.postJson("/v1/sesion/dueno", OwnerLoginRequest("dueno@mitienda.com", temp.temporaryPassword)).body<OwnerTokenResponse>()
        val devices = c.get("/v1/equipos") { header("Authorization", "Bearer ${owner.token}") }.body<List<Device>>()
        assertEquals(2, devices.size)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/equipos/${creds.deviceId}/quitar", Message(), owner.token).status)
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/sesion/ficha", TokenRequest(creds.deviceId, creds.deviceSecret)).status)

        // Respaldo del negocio: base completa y sana.
        val f = server.tenants.backup(creds.businessId)
        assertTrue(server.tenants.integrityOk(f))
        f.delete()
        assertTrue(server.control.adminActivity().any { it.first == "Restableció una contraseña" })
    }
}
