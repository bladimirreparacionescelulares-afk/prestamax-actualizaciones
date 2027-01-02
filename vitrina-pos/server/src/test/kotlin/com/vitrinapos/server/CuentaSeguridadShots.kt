package com.vitrinapos.server

import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test

/**
 * Capturas de la seguridad de Mi cuenta (maquetas S1–S8) con Chromium: Seguridad apagada y encendida, activar en 3 pasos,
 * "Confirma que eres tú", escribir el código (claro, oscuro y celular) y "No fui yo". Solo corre con SEG_SHOTS_DIR
 * (y SEG_GUIA_DIR para las de la guía, en .webp).
 */
class CuentaSeguridadShots {
    private fun node(script: File, vararg args: String) {
        val pb = ProcessBuilder(listOf("node", script.path) + args).redirectErrorStream(true)
        pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
        pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
        val p = pb.start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { out }
    }

    @Test
    fun capturas() {
        val dir = System.getenv("SEG_SHOTS_DIR")?.let(::File)?.also { it.mkdirs() } ?: return
        val guia = System.getenv("SEG_GUIA_DIR")?.let(::File)?.also { it.mkdirs() }
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vcs_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = 18172
        val engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(false)
        val work = Files.createTempDirectory("seg-shots").toFile()
        try {
            val creds = runBlocking { server.signup(SignupRequest("eldanimtr@gmail.com", "Mostrador2026", "Daniel", "Daniel Comunicaciones", "RETAIL", "1234", "Caja 2", "Android")) }!!
            val acc = server.control.accountByEmail("eldanimtr@gmail.com")!!.first.id
            // Lo que ya pasó en la cuenta: el iPhone ayer, la caja en Santo Domingo y 6 intentos fallidos desde Miami.
            val day = 86_400_000L
            val now = System.currentTimeMillis()
            server.control.tx { c ->
                fun at(type: String, browser: String, place: String, ms: Long, sid: String = "") =
                    c.u("INSERT INTO cuenta_acceso(cuenta_id, cuando, tipo, navegador, lugar, sesion, ultimo) VALUES (?, ?, ?, ?, ?, ?, ?)",
                        acc, java.sql.Timestamp(ms), type, browser, place, sid, java.sql.Timestamp(ms))
                repeat(5) { at("fallido", "Chrome en Windows", "Miami, EE. UU.", now - 4 * day + it * 60_000) }
                at("bloqueo", "Chrome en Windows", "Miami, EE. UU.", now - 4 * day + 5 * 60_000)
                at("fallido", "Chrome en Windows", "Miami, EE. UU.", now - 4 * day + 6 * 60_000)
                at("app", "App en Android · Caja 2", "Santo Domingo, RD", now - 3 * day)
                at("mi-cuenta", "Safari en iPhone", "Santiago, RD", now - day + 3_600_000, "sesion-iphone")
                c.u("UPDATE cuenta_acceso SET ultimo = now() WHERE sesion = 'sesion-iphone'")
            }
            val base = "http://127.0.0.1:$port"
            val shots = File(work, "shots.cjs").apply {
                writeText("""
                    const { chromium } = require('playwright');
                    const crypto = require('crypto');
                    function totp(key) {
                      const A = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'; let bits = '';
                      for (const ch of key.replace(/\s/g, '')) bits += A.indexOf(ch).toString(2).padStart(5, '0');
                      const bytes = Buffer.from(bits.match(/.{8}/g).map(b => parseInt(b, 2)));
                      const step = Buffer.alloc(8); step.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 30000)));
                      const h = crypto.createHmac('sha1', bytes).update(step).digest(); const o = h[19] & 15;
                      return String(((h.readUInt32BE(o) & 0x7fffffff) % 1000000)).padStart(6, '0');
                    }
                    (async () => {
                      const [base, out, scale, fid] = process.argv.slice(2);
                      const b = await chromium.launch();
                      async function page(w, h, dark) { const c = await b.newContext({ viewport: { width: w, height: h }, deviceScaleFactor: Number(scale), colorScheme: dark ? 'dark' : 'light', userAgent: w < 600 ? 'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) Safari/604.1' : 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/131.0 Safari/537.36' }); return c.newPage(); }
                      async function shot(p, name, full) { await p.waitForTimeout(400); await p.screenshot({ path: out + '/' + name + '.png', fullPage: !!full }); }
                      async function pass(p) {
                        await p.goto(base + '/cuenta?correo=eldanimtr%40gmail.com'); await p.waitForSelector('#f-entrar:not([hidden])');
                        await p.fill('#f-entrar input[name=password]', 'Mostrador2026'); await p.click('#f-entrar button[type=submit]'); await p.waitForTimeout(900);
                      }
                      let key = '';
                      // Computadora: Seguridad con la verificación apagada (S1).
                      const p = await page(1440, 900);
                      await pass(p); await p.goto(base + '/cuenta#seguridad'); await p.waitForTimeout(900);
                      await shot(p, fid ? 'seguridad-apagada-pc' : 's1-seguridad-apagada-pc', true);
                      // Activar: primero "Confirma que eres tú" (S4) y luego los 3 pasos (S2).
                      await p.click('#dp-activar'); await p.click('#dp-seguir'); await p.waitForSelector('#conf:not([hidden])');
                      await p.fill('#f-conf input[name=password]', 'Mostrador2026'); await shot(p, fid ? 'confirma-que-eres-tu-pc' : 's4-confirmar-pc');
                      await p.click('#conf-si'); await p.waitForSelector('#dpc2.on');
                      key = (await p.textContent('.key')).trim();
                      await shot(p, fid ? 'activar-escanear-pc' : 's2-paso2-pc');
                      await p.click('#otp-dp input'); await p.keyboard.type(totp(key)); await p.waitForSelector('#dpc3.on');
                      await p.check('#c-ok'); await shot(p, fid ? 'activar-codigos-pc' : 's2-paso3-pc');
                      await p.click('#c-fin'); await p.waitForTimeout(900);
                      await shot(p, fid ? 'seguridad-encendida-pc' : 's1b-seguridad-encendida-pc', true);
                      if (!fid) {
                        // Exportar pide confirmar (con el código, porque está encendida).
                        const q = await page(1440, 900); await pass(q);
                        await q.waitForSelector('#f-codigo:not([hidden])'); await q.waitForTimeout(31000); // el código de la activación no sirve dos veces
                        const qc = totp(key); await q.click('#otp-entrar input'); await q.keyboard.type(qc.slice(0, 5));
                        await shot(q, 's3-codigo-pc');
                        await q.keyboard.type(qc.slice(5)); await q.waitForSelector('#app:not([hidden])');
                        await q.goto(base + '/cuenta#exportar'); await q.waitForTimeout(900); await q.click('#exp'); await q.waitForSelector('#conf:not([hidden])');
                        await shot(q, 's4-confirmar-exportar-pc');
                        // Oscuro (S3, por correo no: el mismo paso de la app en oscuro).
                        const d = await page(1440, 900, true); await pass(d); await d.waitForSelector('#f-codigo:not([hidden])'); await shot(d, 's3-codigo-oscuro-pc');
                        await d.click('#a-respaldo'); await shot(d, 's3-respaldo-pc');
                        // "No fui yo".
                        const n = await page(1440, 900); await n.goto(base + '/cuenta/no-fui-yo?t=' + encodeURIComponent(process.env.NOFUIYO || '')); await shot(n, 's5-no-fui-yo-pc');
                      }
                      // Celular (S8): escribir el código y Seguridad.
                      const m = await page(412, 892); await pass(m); await m.waitForSelector('#f-codigo:not([hidden])');
                      await m.click('#otp-entrar input'); await m.keyboard.type('294'); await shot(m, fid ? 'codigo-celular' : 's8-codigo-celular');
                      await m.click('#a-perdi'); await shot(m, fid ? 'perdi-celular' : 's8-perdi-celular');
                      await m.waitForTimeout(31000);
                      const code = totp(key); await m.click('#otp-entrar input >> nth=0'); await m.keyboard.type(code);
                      await m.waitForSelector('#app:not([hidden])'); await m.goto(base + '/cuenta#seguridad'); await m.waitForTimeout(900);
                      await shot(m, fid ? 'seguridad-celular' : 's8-seguridad-celular', true);
                      await b.close();
                    })().catch(e => { console.error(e); process.exit(1); });
                """.trimIndent())
            }
            val link = server.avisos.noFuiYoLink(base, acc, creds.deviceId).substringAfter("t=").let { java.net.URLDecoder.decode(it, Charsets.UTF_8) }
            fun run(out: File, fid: String) {
                val pb = ProcessBuilder(listOf("node", shots.path, base, out.path, "2", fid)).redirectErrorStream(true)
                pb.environment()["NODE_PATH"] = System.getenv("NODE_PATH") ?: "/opt/node22/lib/node_modules"
                pb.environment()["PLAYWRIGHT_BROWSERS_PATH"] = System.getenv("PLAYWRIGHT_BROWSERS_PATH") ?: "/opt/pw-browsers"
                pb.environment()["NOFUIYO"] = link
                val pr = pb.start(); val text = pr.inputStream.bufferedReader().readText()
                check(pr.waitFor() == 0) { text }
            }
            run(dir, "")
            if (guia != null) {
                // Otra vez desde cero (apagada) para las capturas de la guía.
                server.seguridad.disable(acc)
                val tmp = File(work, "guia").apply { mkdirs() }
                run(tmp, "guia")
                tmp.listFiles()!!.forEach { f ->
                    val pr = ProcessBuilder("convert", f.path, "-quality", "82", File(guia, "mi-cuenta-" + f.nameWithoutExtension + ".webp").path).redirectErrorStream(true).start()
                    pr.waitFor(); check(pr.exitValue() == 0) { pr.inputStream.bufferedReader().readText() }
                }
            }
        } finally {
            engine.stop(500, 1000)
            work.deleteRecursively()
            server.tenants.close(); server.control.close()
            DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
        }
    }
}
