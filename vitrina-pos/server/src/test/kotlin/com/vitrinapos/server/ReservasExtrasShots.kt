package com.vitrinapos.server

import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.Bookings
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.SpaExtras
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Masajes: extras dentro de la cita (95). Captura real de la página de reservas de masajes en Chromium (412 px) con
 * "¿Le agregas algo?" y Piedras calientes marcada. Solo corre con RESERVAS_SHOTS_DIR.
 */
class ReservasExtrasShots {
    private fun node(script: File, vararg args: String) {
        val pb = ProcessBuilder(listOf("node", script.path) + args).redirectErrorStream(true)
        pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
        pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
        val pr = pb.start()
        val out = pr.inputStream.bufferedReader().readText()
        pr.waitFor()
        println(out)
        check(pr.exitValue() == 0 && "error de la página" !in out) { out }
    }

    @Test
    fun capturas() {
        val dir = System.getenv("RESERVAS_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vre_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18134
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val work = Files.createTempDirectory("extras-shots").toFile()
        try {
            val creds = runBlocking { server.signup(SignupRequest("spa@armonia.com", "Mostrador2026", "Ana", "Spa Armonía", "SPA", "1234", "Caja 1", "Windows")) }!!
            val repo = server.tenants.repo(creds.businessId)
            repo.applyLocal(Op.SaveSettings(mapOf("phone" to "809-555-0100", "currencySymbol" to "RD$", "spaTherapists" to "Ana:30;Rosa:30")))
            repo.applyLocal(Op.SaveSettings(mapOf("bookingSpa" to Bookings.encode(Bookings.conf(repo.currentSettings(), BookingKind.SPA).copy(on = true,
                slug = "spa-armonia", name = "Spa Armonía", days = "1,2,3,4,5,6,7", open = "09:00", close = "19:00", minHours = 0, maxDays = 14, deposit = false)))))
            fun spa(n: String, price: Long) = repo.applyLocal(Op.SaveProduct(ProductDraft(null, n, "", null, null, 0, price, 0.0, 0.0, "servicio", true, false,
                null, "", isService = true, bookSpa = true), "Dueño")).jsonPrimitive.long
            val relajante = spa("Relajante 60 min", 250_000)
            spa("Facial 60 min", 200_000)
            val id = SpaExtras.newId()
            repo.applyLocal(Op.SaveSpaExtra(id, "Piedras calientes", 40_000, 0, listOf(relajante)))
            repo.applyLocal(Op.SaveSpaExtra(id + 1, "Aromaterapia", 25_000, 0, listOf(relajante)))
            repo.applyLocal(Op.SaveSpaExtra(id + 2, "15 minutos más", 60_000, 15, listOf(relajante)))
            server.control.syncBookingSlugs(creds.businessId, mapOf("" to "spa-armonia", BookingKind.SPA to "spa-armonia"))

            val shots = File(work, "capturar.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    (async () => {
                      const [base, out] = process.argv.slice(2);
                      const b = await chromium.launch();
                      const ctx = await b.newContext({ viewport: { width: 412, height: 892 }, deviceScaleFactor: 2, locale: 'es-DO' });
                      const p = await ctx.newPage(); p.on('pageerror', e => console.log('error de la página:', e.message));
                      await p.goto(base + '/reservas/spa-armonia'); await p.waitForTimeout(1200);
                      await p.locator('.svc', { hasText: 'Relajante 60 min' }).click(); await p.waitForTimeout(300);
                      await p.locator('.svc', { hasText: 'Piedras calientes' }).click(); await p.waitForTimeout(300);
                      await p.screenshot({ path: out + '/reservas-extras-celular.png', fullPage: true });
                      console.log('total:', (await p.locator('.lines .tot').innerText()).replace(/\s+/g, ' '));
                      console.log('barra:', (await p.locator('.bar .sum').innerText()).replace(/\s+/g, ' '));
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            node(shots, "http://127.0.0.1:$port", dir.path)
        } finally {
            engine.stop(500, 1000)
            work.deleteRecursively()
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
