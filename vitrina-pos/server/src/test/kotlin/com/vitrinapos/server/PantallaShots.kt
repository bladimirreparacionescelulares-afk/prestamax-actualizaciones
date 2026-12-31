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
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Capturas reales de la pantalla para clientes en Chrome (1920 x 1080), con el servidor de verdad y datos de ejemplo.
 * Solo corre con TVSHOTS_DIR (carpeta de las capturas) y TVSHOTS_MEDIA (carpeta con oferta.mp4, consejo.jpg y fotos de productos).
 */
class PantallaShots {
    private val json = Json(Op.json) { explicitNulls = false }

    @Test
    fun capturas() {
        val dir = System.getenv("TVSHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val media = File(System.getenv("TVSHOTS_MEDIA") ?: return)
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18093
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        try {
            val creds: DeviceCredentials = runBlocking { server.signup(SignupRequest("tv@farmacia.com", "Mostrador2026", "Bladimir", "Farmacia Los Ángeles", "PHARMACY", "1234", "Caja 1", "Windows")) }!!
            val biz = creds.businessId
            server.control.addExtraModule(biz, Modules.TV, 0)
            val repo = server.tenants.repo(biz)
            // Fotos de los productos en oferta.
            val ids = listOf("Vitamina C 1000 mg" to ("vitc.jpg" to 45000L), "Protector solar FPS 50" to ("solar.jpg" to 89500L), "Suero oral 500 ml" to ("suero.jpg" to 9500L)).map { (n, f) ->
                File(media, f.first).copyTo(File(repo.imagesDir, "tv_" + f.first), overwrite = true)
                // La vitamina C lleva una oferta por cantidad: sale "2 por RD$ 750" con el precio normal tachado.
                val packs = if (f.first == "vitc.jpg") listOf(Pack("", 2.0, 75000, deal = true)) else null
                repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, "", null, null, 1000, f.second, 10.0, 1.0, "und", false, true, "tv_" + f.first, "", packs = packs), "Dueño")).toString().toLong()
            }
            listOf("SENASA", "ARS Humano", "Universal", "Palic", "Mapfre Salud", "Renacer").forEach { repo.applyLocal(Op.SaveInsurer(null, it, "", 80, 30)) }
            // Los videos y fotos, como si se hubieran subido.
            val tvDir = File(server.tenants.dir(biz), "pantalla").apply { mkdirs() }
            File(media, "oferta.mp4").copyTo(File(tvDir, "ofertavitaminac01.mp4"), overwrite = true)
            File(media, "consejo.jpg").copyTo(File(tvDir, "consejosalud00001.jpg"), overwrite = true)
            val list = listOf(CustomerTv.Media("ofertavitaminac01.mp4", "Vitamina C oferta", CustomerTv.VIDEO), CustomerTv.Media("consejosalud00001.jpg", "Consejo de salud", CustomerTv.PHOTO, 20))
            repo.applyLocal(Op.SaveSettings(mapOf(
                "phone" to "809-555-0123", "address" to "Av. Duarte 45, Santiago", "currencySymbol" to "RD$",
                "tvMedia" to CustomerTv.formatMedia(list), "tvHours" to "123456=08:00-22:00;7=09:00-18:00",
                "tvServices" to "Toma de presión=0\nPrueba de glucosa=15000\nAplicación de inyecciones=10000",
                "tvTicker" to "💡 Consejo: guarde sus medicamentos lejos del calor y la humedad\nPregunte por el genérico: mismo principio activo, mejor precio\nTraiga su receta y su carnet del seguro",
                "tvPharmacist" to "Lic. María Gómez", "tvOffers" to "true", "tvOfferIds" to ids.joinToString(","),
            )))
            PantallaTv(server).newCode(repo, biz, "Dueño", "Nube", com.vitrinapos.data.MAIN_BRANCH)
            val st = repo.currentSettings()
            val page = "http://127.0.0.1:$port/tv/ver#$biz.${st.tvKey}"
            val http = HttpClient.newHttpClient()
            fun post(path: String, body: String, token: String? = null): String {
                val b = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).header("Content-Type", "application/json")
                token?.let { b.header("Authorization", "Bearer $it") }
                return http.send(b.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body()
            }
            val token = json.decodeFromString(TokenResponse.serializer(), post("/v1/sesion/ficha", json.encodeToString(TokenRequest.serializer(), TokenRequest(creds.deviceId, creds.deviceSecret)))).token
            val cart = CustomerTv.cartFrom(listOf(
                CartLine(1, "Losartán 50 mg", "", 2.0, 65000, 0, false, null, true),
                CartLine(2, "Amoxicilina 500 mg", "", 1.0, 29000, 0, false, null, true),
                CartLine(3, "Crema hidratante", "", 1.0, 38000, 0, true, null, true),
            ), 0, SaleInsurance(1, "ARS Humano", "AF-1", "AU-1", 74900), 197000)
            fun live(c: CustomerTv.LiveCart?, turn: Int? = null) = post("/v1/tv/vivo", json.encodeToString(CustomerTv.LiveReq.serializer(), CustomerTv.LiveReq(c, turn)), token)
            fun settings(vararg kv: Pair<String, String>) = repo.applyLocal(Op.SaveSettings(kv.toMap()))
            val script = File(dir, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [url, ...shots] = process.argv.slice(2);
                      const b = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--autoplay-policy=no-user-gesture-required'] });
                      const p = await b.newPage({ viewport: { width: 1920, height: 1080 } });
                      p.on('console', m => console.log('consola:', m.text()));
                      p.on('pageerror', e => console.log('error de la página:', e.message));
                      await p.goto(url);
                      let t0 = Date.now();
                      for (const s of shots) { const [ms, file] = s.split('='); const wait = +ms - (Date.now() - t0); if (wait > 0) await p.waitForTimeout(wait); await p.screenshot({ path: file }); }
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            fun capture(url: String, vararg shots: Pair<Int, String>) {
                val pb = ProcessBuilder(listOf("node", script.path, url) + shots.map { "${it.first}=${File(dir, it.second).path}" }).redirectErrorStream(true)
                pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
                val pr = pb.start()
                val out = pr.inputStream.bufferedReader().readText()
                pr.waitFor()
                if (out.isNotBlank()) println(out)
            }
            capture("http://127.0.0.1:$port/tv?otro=1", 800 to "0-escribir-codigo.png")
            // Cobrando: "Su compra" nunca encima del video.
            live(cart)
            settings("tvTemplate" to "1")
            capture(page, 3500 to "1-columna-derecha-cobrando.png")
            settings("tvTemplate" to "2")
            capture(page, 3500 to "2-video-con-tarjetas-cobrando.png")
            settings("tvTemplate" to "3")
            capture(page, 3500 to "3-video-con-ofertas-cobrando.png")
            live(cart.copy(state = CustomerTv.PAID))
            capture(page, 2500 to "3-video-con-ofertas-gracias.png")
            // Sin cobrar: vuelven las ofertas.
            live(CustomerTv.cartFrom(emptyList(), 0, null, 0))
            capture(page, 3500 to "3-video-con-ofertas.png", 11500 to "3-video-con-ofertas-foto.png")
            settings("tvTemplate" to "2")
            capture(page, 3500 to "2-video-con-tarjetas.png", 11500 to "2-video-con-tarjetas-foto.png")
            // Pantalla completa: solo los videos y fotos (la foto es vertical: lo que sobra queda en negro).
            settings("tvTemplate" to "4")
            live(cart)
            capture(page, 3500 to "4-pantalla-completa-video.png", 11500 to "4-pantalla-completa-foto-vertical.png")
            live(CustomerTv.cartFrom(emptyList(), 0, null, 0))
            // Con turnos y sin letrero.
            settings("tvTemplate" to "2", "tvTurns" to "true", "tvTicker" to "")
            live(null, 23)
            capture(page, 3500 to "2-video-con-tarjetas-turno.png")
            settings("tvTemplate" to "4", "tvMedia" to "")
            capture(page, 2500 to "4-pantalla-completa-sin-videos.png")
            script.delete()
        } finally {
            engine.stop(500, 1000)
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
