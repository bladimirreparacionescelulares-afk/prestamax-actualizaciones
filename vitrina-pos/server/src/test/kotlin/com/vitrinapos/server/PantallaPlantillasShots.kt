package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.Op
import com.vitrinapos.data.Pack
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.SaleInsurance
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.sql.DriverManager
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Las 5 plantillas de la pantalla para clientes en Chrome (1920 x 1080 y 1280 x 720), con el servidor de verdad y datos
 * de ejemplo: una tienda de celulares (con fotos y sin fotos, video y sin video), una farmacia y un colmado.
 * Hace sus propias fotos de ejemplo (y un video corto si hay ffmpeg). Solo corre con TVSHOTS_DIR (carpeta de las capturas).
 */
class PantallaPlantillasShots {
    private val json = Json(Op.json) { explicitNulls = false }

    /** Una imagen de ejemplo: un degradado con un título (la "foto" del anuncio o del producto). */
    private fun imagen(file: File, w: Int, h: Int, a: Color, b: Color, titulo: String, sub: String = "") {
        val im = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = im.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.paint = GradientPaint(0f, 0f, a, w.toFloat(), h.toFloat(), b)
        g.fillRect(0, 0, w, h)
        g.color = Color(255, 255, 255, 40)
        g.fillOval((w * 0.62).toInt(), (-h * 0.2).toInt(), (h * 0.9).toInt(), (h * 0.9).toInt())
        g.color = Color.WHITE
        g.font = Font("DejaVu Sans", Font.BOLD, h / 9)
        g.drawString(titulo, w / 16, (h * 0.78).toInt())
        if (sub.isNotEmpty()) { g.font = Font("DejaVu Sans", Font.PLAIN, h / 24); g.drawString(sub, w / 16, (h * 0.86).toInt()) }
        g.dispose()
        ImageIO.write(im, "jpg", file)
    }

    @Test
    fun capturas() {
        val dir = System.getenv("TVSHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val media = Files.createTempDirectory("tv-medios").toFile()
        imagen(File(media, "promo.jpg"), 1600, 900, Color(0x0b1a3a), Color(0x6b2fa3), "NUEVOS GALAXY A", "30 % de descuento · solo esta semana")
        imagen(File(media, "promo2.jpg"), 1600, 900, Color(0x0f5a4c), Color(0x1fa2ff), "REPARACIÓN EN 1 HORA", "Pantallas, baterías y centros de carga")
        imagen(File(media, "privacy.jpg"), 400, 400, Color(0x222222), Color(0x555555), "AG")
        imagen(File(media, "sim.jpg"), 400, 400, Color(0x3b4cc0), Color(0x7a8cff), "SIM")
        // Un video corto (si hay ffmpeg): para ver que corre sin barra.
        val mp4 = File(media, "anuncio.mp4")
        runCatching {
            ProcessBuilder("ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=25:duration=6", "-pix_fmt", "yuv420p", "-c:v", "libx264", mp4.path)
                .redirectErrorStream(true).start().waitFor()
        }
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18096
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val http = HttpClient.newHttpClient()
        try {
            val script = File(dir, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [size, url, ...shots] = process.argv.slice(2);
                      const [w, h] = size.split('x').map(Number);
                      const b = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--autoplay-policy=no-user-gesture-required'] });
                      const p = await b.newPage({ viewport: { width: w, height: h } });
                      p.on('pageerror', e => console.log('error de la página:', e.message));
                      await p.goto(url);
                      let t0 = Date.now();
                      for (const s of shots) { const [ms, file] = s.split('='); const wait = +ms - (Date.now() - t0); if (wait > 0) await p.waitForTimeout(wait); await p.screenshot({ path: file }); }
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            fun capture(url: String, vararg shots: Pair<Int, String>, size: String = "1920x1080") {
                val pb = ProcessBuilder(listOf("node", script.path, size, url) + shots.map { "${it.first}=${File(dir, it.second).path}" }).redirectErrorStream(true)
                pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
                val pr = pb.start()
                val out = pr.inputStream.bufferedReader().readText()
                pr.waitFor()
                if (out.isNotBlank()) println(out)
            }
            fun post(path: String, body: String, token: String? = null): String {
                val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header("Content-Type", "application/json")
                token?.let { b.header("Authorization", "Bearer $it") }
                return http.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body()
            }
            // Un horario que esté abierto ahora (hora de RD) y con un día cerrado, para ver "Abierto · cierra …" y "Domingo: Cerrado".
            val now = com.vitrinapos.data.Time.local(com.vitrinapos.data.Time.now())
            val today = com.vitrinapos.data.Bookings.dayNumber(now.dayOfWeek)
            val days = if (today == 7) "123457" else "123456"
            val open = (now.hour - 3).coerceAtLeast(0)
            val close = (now.hour + 3).coerceAtMost(24)
            val abierto = "$days=${"%02d".format(open)}:00-${if (close == 24) "24:00" else "%02d:00".format(close)}"

            class Shop(val biz: Long, val token: String) {
                val repo = server.tenants.repo(biz)
                val ids = LinkedHashMap<String, Long>()
                val cats = HashMap<String, Long>()
                fun product(name: String, price: Long, cat: String? = null, photo: String? = null, unit: String = "und", service: Boolean = false, packs: List<Pack>? = null) {
                    val catId = cat?.let { c -> cats.getOrPut(c) { repo.applyLocal(Op.SaveCategory(null, c, 0)).toString().toLong() } }
                    val img = photo?.let { File(media, it).copyTo(File(repo.imagesDir, "tv_$it"), overwrite = true); "tv_$it" }
                    ids[name] = repo.applyLocal(Op.SaveProduct(ProductDraft(null, name, "", catId, null, price / 2, price, 20.0, 1.0, unit, false, !service, img, "",
                        isService = service, packs = packs), "Dueño")).toString().toLong()
                }
                fun ids(vararg names: String) = names.map { ids.getValue(it) }
                fun settings(vararg kv: Pair<String, String>) = repo.applyLocal(Op.SaveSettings(kv.toMap()))
                fun media(vararg files: String) {
                    val tvDir = File(server.tenants.dir(biz), "pantalla").apply { mkdirs() }
                    val list = files.mapIndexed { i, f ->
                        val name = "medio${i}ejemplo0001.${f.substringAfterLast('.')}"
                        File(media, f).copyTo(File(tvDir, name), overwrite = true)
                        CustomerTv.Media(name, f, if (f.endsWith(".mp4")) CustomerTv.VIDEO else CustomerTv.PHOTO, 3)
                    }
                    settings("tvMedia" to CustomerTv.formatMedia(list))
                }
                fun page(): String {
                    if (repo.currentSettings().tvKey.isBlank()) PantallaTv(server).newCode(repo, biz, "Dueño", "Nube", com.vitrinapos.data.MAIN_BRANCH)
                    return "http://127.0.0.1:$port/tv/ver#$biz.${repo.currentSettings().tvKey}"
                }
                fun live(c: CustomerTv.LiveCart?) = post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(c)), token)
            }
            fun shop(email: String, name: String, type: String): Shop {
                val creds: DeviceCredentials = runBlocking { server.signup(SignupRequest(email, "Mostrador2026", "Dueño", name, type, "1234", "Caja 1", "Windows")) }!!
                server.control.addExtraModule(creds.businessId, Modules.TV, 0)
                val token = json.decodeFromString(TokenResponse.serializer(), post("/v1/sesion/ficha", json.encodeToString(TokenRequest.serializer(), TokenRequest(creds.deviceId, creds.deviceSecret)))).token
                return Shop(creds.businessId, token).also { it.settings("currencySymbol" to "RD$", "phone" to "849-409-8756") }
            }
            fun extra(e: CustomerTv.Extra) = "tvExtra" to CustomerTv.formatExtra(e)
            val vacio = CustomerTv.cartFrom(emptyList(), 0, null, 0)

            // ================= Tienda de celulares =================
            val cel = shop("tv@celulares.com", "Tecno Celular RD", "PHONES")
            cel.product("Matte Privacy 17 Pro Max", 25000, "Micas y protectores", "privacy.jpg")
            cel.product("Mica cristal A54", 25000, "Micas y protectores")
            cel.product("Mica cristal iPhone 15", 30000, "Micas y protectores")
            cel.product("Protectores oscuros", 15000, "Micas y protectores", packs = listOf(Pack("", 2.0, 20000, deal = true)))
            cel.product("Cover silicona", 35000, "Micas y protectores")
            cel.product("SIM Card Altice (Puesto 2)", 10000, "Accesorios", "sim.jpg")
            cel.product("Cargador 20W USB-C", 90000, "Accesorios")
            cel.product("Cable USB-C 1 m", 35000, "Accesorios")
            cel.product("Audífonos Bluetooth", 120000, "Accesorios")
            cel.product("Power bank 10,000 mAh", 150000, "Accesorios")
            cel.product("Funda antigolpes transparente para Samsung Galaxy A15 5G con protector de cámara", 45000, "Accesorios")
            cel.product("Cambio de pantalla", 250000, "Reparaciones", service = true)
            cel.product("Cambio de batería", 120000, "Reparaciones", service = true)
            cel.product("Centro de carga", 90000, "Reparaciones", service = true)
            cel.product("Software y desbloqueo", 50000, "Reparaciones", service = true)
            cel.media("promo.jpg")
            cel.settings(
                "businessTagline" to "Tu solución tecnológica en un solo lugar", "tvTemplate" to "1", "tvHours" to abierto,
                "tvCards" to "OFFERS,REPAIR_STATUS,WARRANTY,DELIVERY,LIVE,HOURS,TICKER",
                "tvOfferIds" to cel.ids("Matte Privacy 17 Pro Max", "SIM Card Altice (Puesto 2)", "Protectores oscuros", "Audífonos Bluetooth",
                    "Funda antigolpes transparente para Samsung Galaxy A15 5G con protector de cámara").joinToString(","),
                "tvTicker" to "Protectores oscuros a RD$ 100 todos los sábados\n30 % de descuento en Galaxy gama A\n30 días de garantía en reparaciones",
                extra(CustomerTv.Extra(offersTitle = "Ofertas de hoy", warranty = "30 días en todas las reparaciones",
                    prices = cel.ids("Matte Privacy 17 Pro Max", "Mica cristal A54", "Mica cristal iPhone 15", "Protectores oscuros", "Cover silicona",
                        "SIM Card Altice (Puesto 2)", "Cargador 20W USB-C", "Cable USB-C 1 m", "Audífonos Bluetooth", "Power bank 10,000 mAh",
                        "Cambio de pantalla", "Cambio de batería", "Centro de carga", "Software y desbloqueo"),
                    priceNotes = mapOf(cel.ids.getValue("Cambio de pantalla").toString() to "desde · según modelo"))),
            )
            val celPage = cel.page()
            capture(celPage, 3500 to "1-celulares-columna-video.png")
            capture(celPage, 3500 to "1-celulares-1280x720.png", size = "1280x720")
            cel.live(CustomerTv.cartFrom(listOf(
                CartLine(1, "Matte Privacy 17 Pro Max", "", 1.0, 25000, 0, false, null, true),
                CartLine(2, "Cargador 20W USB-C", "", 1.0, 90000, 0, false, null, true),
                CartLine(3, "Cable USB-C 1 m", "", 2.0, 35000, 0, false, null, true),
            ), 0, null, 185000))
            capture(celPage, 3500 to "1-celulares-cobrando.png")
            cel.settings("tvTemplate" to "2")
            capture(celPage, 3500 to "2-celulares-video-columna-cobrando.png")
            cel.live(vacio)
            capture(celPage, 3500 to "2-celulares-video-columna.png")
            cel.settings("tvTemplate" to "3")
            capture(celPage, 3500 to "3-celulares-video-ofertas-abajo.png")
            capture(celPage, 3500 to "3-celulares-1280x720.png", size = "1280x720")
            cel.settings("tvTemplate" to "4", "tvCorner" to "true")
            capture(celPage, 3500 to "4-celulares-solo-video-esquina.png")
            // El video de verdad (sin barra) y el cruce suave entre dos fotos.
            if (mp4.isFile && mp4.length() > 0) {
                cel.media("anuncio.mp4", "promo2.jpg")
                cel.settings("tvTemplate" to "1")
                capture(celPage, 3000 to "1-celulares-con-video-corriendo.png", 5650 to "cruce-video-a-foto-1.png", 5950 to "cruce-video-a-foto-2.png", 6300 to "cruce-video-a-foto-3.png")
            }
            cel.media("promo.jpg", "promo2.jpg")
            cel.settings("tvTemplate" to "4", "tvCorner" to "false")
            capture(celPage, 3000 to "4-solo-video-sin-esquina.png")
            // Sin videos: el logo, el nombre y "¡Bienvenidos!".
            cel.settings("tvMedia" to "", "tvTemplate" to "2")
            capture(celPage, 3500 to "2-celulares-sin-video-logo.png")
            cel.settings("tvTemplate" to "1")
            capture(celPage, 3500 to "1-celulares-sin-video-logo.png")
            cel.settings("tvTemplate" to "5")
            capture(celPage, 3500 to "5-celulares-precios.png")
            capture(celPage, 3500 to "5-celulares-precios-1280x720.png", size = "1280x720")
            // Pocos productos: filas más grandes.
            cel.settings(extra(CustomerTv.parseExtra(cel.repo.currentSettings().tvExtra).copy(prices = cel.ids("Matte Privacy 17 Pro Max", "Mica cristal A54",
                "SIM Card Altice (Puesto 2)", "Cargador 20W USB-C", "Cambio de pantalla", "Cambio de batería"))))
            capture(celPage, 3500 to "5-celulares-precios-pocos.png")

            // ================= Farmacia =================
            val far = shop("tv@farmacia.com", "Farmacia Los Ángeles", "PHARMACY")
            far.product("Acetaminofén 500 mg (caja 24)", 18500, "Medicamentos")
            far.product("Losartán 50 mg", 65000, "Medicamentos")
            far.product("Amoxicilina 500 mg", 29000, "Medicamentos")
            far.product("Ibuprofeno 400 mg", 22000, "Medicamentos")
            far.product("Vitamina C 1000 mg", 45000, "Vitaminas", packs = listOf(Pack("", 2.0, 75000, deal = true)))
            far.product("Complejo B", 38000, "Vitaminas")
            far.product("Omega 3", 89500, "Vitaminas")
            far.product("Protector solar FPS 50", 89500, "Cuidado personal")
            far.product("Crema hidratante", 38000, "Cuidado personal")
            far.product("Suero oral 500 ml", 9500, "Cuidado personal")
            listOf("SENASA", "ARS Humano", "Universal", "Palic", "Mapfre Salud", "Renacer").forEach { far.repo.applyLocal(Op.SaveInsurer(null, it, "", 80, 30)) }
            far.media("promo2.jpg")
            far.settings(
                "address" to "Av. Duarte 45, Santiago", "tvTemplate" to "1", "tvHours" to abierto,
                "tvServices" to "Toma de presión=0\nPrueba de glucosa=15000\nAplicación de inyecciones=10000",
                "tvTicker" to "💡 Guarde sus medicamentos lejos del calor\nPregunte por el genérico: mismo principio activo, mejor precio\nTraiga su receta y su carnet del seguro",
                "tvPharmacist" to "Lic. María Gómez", "tvOffers" to "true",
                "tvOfferIds" to far.ids("Vitamina C 1000 mg", "Protector solar FPS 50", "Suero oral 500 ml", "Acetaminofén 500 mg (caja 24)").joinToString(","),
                extra(CustomerTv.Extra(prices = far.ids.values.toList())),
            )
            val farPage = far.page()
            capture(farPage, 3500 to "1-farmacia-columna-video.png")
            // Las tarjetas de abajo se turnan a los 15 s: entran en fila (una animación distinta cada vez).
            capture(farPage, *(0 until 10).map { 14400 + it * 140 to "animacion-tarjetas-$it.png" }.toTypedArray())
            // El turno, fijo debajo de la marca; al llamar el siguiente brilla sin moverse.
            far.settings("tvTurns" to "true")
            post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(null, 23)), far.token)
            Thread {
                Thread.sleep(4500)
                post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(null, 24)), far.token)
            }.start()
            capture(farPage, 3500 to "1-farmacia-turno.png", 7300 to "1-farmacia-turno-llamando.png")
            far.settings("tvTurns" to "false")
            far.live(CustomerTv.cartFrom(listOf(
                CartLine(1, "Losartán 50 mg", "", 2.0, 65000, 0, false, null, true),
                CartLine(2, "Amoxicilina 500 mg", "", 1.0, 29000, 0, false, null, true),
            ), 0, SaleInsurance(1, "ARS Humano", "AF-1", "AU-1", 74900), 84100))
            capture(farPage, 3500 to "1-farmacia-cobrando-con-seguro.png")
            far.live(vacio)
            far.settings("tvTemplate" to "2", "tvTurns" to "true")
            far.live(null)
            post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(null, 23)), far.token)
            capture(farPage, 3500 to "2-farmacia-video-columna-turno.png")
            far.settings("tvTemplate" to "3", "tvTurns" to "false")
            capture(farPage, 3500 to "3-farmacia-video-ofertas-abajo.png")
            // Cerrada ahora: "Cerrado · abre mañana …".
            val manana = (today % 7) + 1
            far.settings("tvTemplate" to "5", "tvHours" to "$manana=08:00-20:00")
            capture(farPage, 3500 to "5-farmacia-precios-cerrada.png")

            // ================= Colmado =================
            val col = shop("tv@colmado.com", "Colmado La Esquina", "COLMADO")
            col.product("Arroz Campo 5 lb", 19500, "Víveres")
            col.product("Aceite Crisol 32 oz", 24500, "Víveres")
            col.product("Habichuelas rojas lb", 9000, "Víveres", unit = "lb")
            col.product("Espagueti Milano", 4500, "Víveres")
            col.product("Refresco 2 L", 11000, "Bebidas", packs = listOf(Pack("", 2.0, 20000, deal = true)))
            col.product("Presidente grande", 17500, "Bebidas")
            col.product("Agua 5 galones", 9000, "Bebidas")
            col.product("Salami Induveca", 32000, "Carnes y embutidos", unit = "lb")
            col.product("Queso de freír", 26000, "Carnes y embutidos", unit = "lb")
            col.product("Pollo entero", 9500, "Carnes y embutidos", unit = "lb")
            col.product("Huevos", 900, "Carnes y embutidos", packs = listOf(Pack("", 30.0, 25000, deal = true)))
            col.media("promo2.jpg")
            col.settings(
                "tvTemplate" to "1", "tvHours" to "1234567=07:00-23:00",
                "tvOfferIds" to col.ids("Arroz Campo 5 lb", "Pollo entero", "Refresco 2 L", "Huevos").joinToString(","),
                "tvServices" to "Hielo en funda=6000\nGas propano (libra)=14500\nAgua 5 galones=9000",
                "tvTicker" to "🛵 Llevamos a tu casa en 20 minutos\n🧊 Cerveza bien fría\n📱 Recargas a todas las compañías",
                extra(CustomerTv.Extra(payNote = "Fiamos a clientes de la casa", recharges = "Recargas Claro · Altice · Viva\nPago de luz y agua\nLotería y quinielas",
                    deliveryTitle = "Delivery gratis", deliveryNote = "desde RD$ 500", prices = col.ids.values.toList(),
                    priceNotes = mapOf(col.ids.getValue("Presidente grande").toString() to "bien fría"))),
            )
            val colPage = col.page()
            capture(colPage, 3500 to "1-colmado-columna-video.png")
            col.settings("tvTemplate" to "5")
            capture(colPage, 3500 to "5-colmado-precios.png")
            // Con la tarjeta Turnos: el turno en la cabecera del menú.
            col.settings("tvCards" to "OFFERS,PAY,RECHARGE,SERVICES,DELIVERY,LIVE,HOURS,TICKER,TURNS")
            post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(null, 7)), col.token)
            capture(colPage, 3500 to "5-colmado-precios-turno.png")

            // ================= Masajes y lavadero: la tarjeta del turno con su estilo =================
            val spa = shop("tv@spa.com", "Spa Armonía", "SPA")
            spa.product("Masaje relajante 60 min", 180000, "Masajes", service = true)
            spa.product("Limpieza facial 45 min", 150000, "Faciales", service = true)
            spa.media("promo2.jpg")
            spa.settings("tvTemplate" to "2", "tvHours" to abierto, "tvCards" to "TURNS,OFFERS,HOURS,TICKER",
                "tvOfferIds" to spa.ids("Masaje relajante 60 min", "Limpieza facial 45 min").joinToString(","),
                "tvTicker" to "Regala bienestar: tarjetas de regalo disponibles")
            post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(null, 12)), spa.token)
            capture(spa.page(), 3500 to "2-masajes-turno.png")
            val lav = shop("tv@lavadero.com", "Lavadero El Brillo", "CARWASH")
            lav.media("promo.jpg")
            lav.settings("tvTemplate" to "4", "tvCorner" to "true", "tvCards" to "TURNS")
            post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(null, 31)), lav.token)
            capture(lav.page(), 3500 to "4-lavadero-solo-video-turno.png")
            script.delete()
        } finally {
            engine.stop(500, 1000)
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
