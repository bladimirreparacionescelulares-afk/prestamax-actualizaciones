package com.vitrinapos.server

import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Capturas reales de las páginas de reservas separadas en Chromium (412 px): la del lavadero (…/bladitech-lavado) y la de
 * masajes (…/bladitech-spa), cada una con su nombre, su color y su horario. Solo corre con RESERVAS_SHOTS_DIR (con
 * RESERVAS_GUIA_DIR también las de la guía, a 1x).
 */
class ReservasShots {
    private fun node(script: File, vararg args: String) {
        val pb = ProcessBuilder(listOf("node", script.path) + args).redirectErrorStream(true)
        pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
        pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
        val pr = pb.start()
        val out = pr.inputStream.bufferedReader().readText()
        pr.waitFor()
        println(out)
        check(pr.exitValue() == 0) { out }
    }

    @Test
    fun capturas() {
        val dir = System.getenv("RESERVAS_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vrs_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18133
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val work = Files.createTempDirectory("reservas-shots").toFile()
        try {
            val creds = runBlocking { server.signup(SignupRequest("bladi@tech.com", "Mostrador2026", "Bladimir", "Bladitech", "CARWASH", "1234", "Caja 1", "Windows")) }!!
            server.control.addExtraModule(creds.businessId, Modules.SPA, 0)
            val repo = server.tenants.repo(creds.businessId)
            runBlocking { repo.seedWashServices() }
            repo.applyLocal(Op.SaveSettings(mapOf("modSpa" to "true", "phone" to "849-409-8756", "currencySymbol" to "RD$", "spaTherapists" to "Bladimir Rodríguez:30;José Reyes:30")))
            val s = repo.currentSettings()
            repo.applyLocal(Op.SaveSettings(mapOf(
                "bookingSlug" to "bladitech-lavado",
                "bookingWash" to Bookings.encode(Bookings.conf(s, BookingKind.WASH).copy(on = true, slug = "bladitech-lavado", name = "Bladi Car Wash", color = "azul",
                    days = "1,2,3,4,5,6", open = "08:00", close = "18:00", minHours = 0, maxDays = 14)),
                "bookingSpa" to Bookings.encode(Bookings.conf(s, BookingKind.SPA).copy(on = true, slug = "bladitech-spa", name = "Bladi Spa", color = "rosa",
                    days = "2,3,4,5,6,7", open = "10:00", close = "20:00", minHours = 0, maxDays = 14)),
            )))
            val motor = repo.db.productQueries.selectActive().executeAsList().first { it.name == "Lavado de motor" }.id
            repo.applyLocal(Op.SaveSettings(mapOf("bookingWash" to Bookings.encode(Bookings.conf(repo.currentSettings(), BookingKind.WASH).copy(hidden = "$motor")))))
            fun spa(n: String, price: Long, book: Boolean) = repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false,
                null, "", isService = true, bookSpa = book), "Dueño"))
            spa("Limpieza facial 45 min", 150_000, true); spa("Masaje descontracturante", 220_000, true); spa("Masaje relajante", 180_000, true)
            spa("Piedras calientes 90 min", 280_000, true); spa("Lavado de KIA K5", 90_000, false); spa("Revisión Sistema de Cámaras", 250_000, false)
            server.control.syncBookingSlugs(creds.businessId, mapOf("" to "bladitech-lavado", BookingKind.WASH to "bladitech-lavado", BookingKind.SPA to "bladitech-spa"))

            val base = "http://127.0.0.1:$port"
            val shots = File(work, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out, scale, full] = process.argv.slice(2);
                      const b = await chromium.launch();
                      const page = async () => { const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: +scale, locale: 'es-DO' });
                        const p = await ctx.newPage(); p.on('pageerror', e => console.log('error de la página:', e.message)); return p; };
                      let p = await page();
                      await p.goto(base + '/reservas/bladitech-lavado'); await p.waitForTimeout(1500);
                      await p.screenshot({ path: out + '/reservas-pagina-lavadero-celular.png', fullPage: full === 'si' });
                      p = await page();
                      await p.goto(base + '/reservas/bladitech-spa'); await p.waitForTimeout(1500);
                      await p.screenshot({ path: out + '/reservas-pagina-masajes-celular.png', fullPage: full === 'si' });
                      console.log('masajes:', (await p.locator('.svc .name b').allTextContents()).join(' | '));
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            node(shots, base, dir.path, "2", "si")
            // Para la guía (9.10): a 1x y solo lo que se ve en la pantalla.
            System.getenv("RESERVAS_GUIA_DIR")?.let(::File)?.also { it.mkdirs() }?.let { node(shots, base, it.path, "1", "no") }
        } finally {
            engine.stop(500, 1000)
            work.deleteRecursively()
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
