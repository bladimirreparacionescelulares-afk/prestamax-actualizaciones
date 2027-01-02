package com.vitrinapos

import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.SellerCheck
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.MiniHttpClient
import com.vitrinapos.net.PairRequest
import com.vitrinapos.net.PairResponse
import com.vitrinapos.net.SyncClient
import com.vitrinapos.net.SyncServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Pruebas de ataque de la fase 2 de seguridad en la red del local: unir un equipo con el código de 6 números ya no deja
 * sacar la llave escuchando la red ni adivinar el código probando, un equipo quitado no vuelve solo, y una venta sin
 * conexión no se puede poner a nombre de alguien que no entró en ese equipo.
 */
class SeguridadRedLocalTest {
    private fun dir(n: String) = Files.createTempDirectory(n).toFile()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun <T> principal(block: suspend (Repository, SyncServer, Int) -> T): T = runBlocking {
        val r = Repository(ServerLikePlatform(dir("principal")))
        val port = java.net.ServerSocket(0).use { it.localPort }
        val server = SyncServer(r, { "Caja 1" }, "Prueba", port)
        server.start()
        try { block(r, server, port) } finally { server.stop(); r.close() }
    }

    /** Lo que manda un equipo para unirse (como lo vería alguien escuchando la red). */
    private fun rawPair(port: Int, secret: String, req: PairRequest): ByteArray {
        val body = Crypto.seal(Crypto.keyFromSecret(secret), json.encodeToString(PairRequest.serializer(), req).toByteArray())
        return MiniHttpClient.post("127.0.0.1", port, "/pair", body)
    }

    @Test
    fun escucharLaRedYAdivinarElCodigoNoDaLaLlave() = principal { _, server, port ->
        val code = server.pairCode.value.code
        val mine = Crypto.ephemeralPair()
        val raw = rawPair(port, code, PairRequest("equipo-a", "Caja 2", "Prueba", pub = Crypto.publicText(mine.public)))
        // Quien escuchó y adivinó el código abre la respuesta... pero la llave del equipo no está ahí.
        val seen = json.decodeFromString(PairResponse.serializer(), String(Crypto.open(Crypto.keyFromSecret(code), raw)))
        assertEquals("", seen.keyHex, "la llave no viaja protegida solo por el código")
        assertTrue(seen.pub.isNotBlank() && seen.boxed.isNotBlank())
        // Sin la llave privada de un solo uso del equipo no se abre (otra llave privada no sirve).
        val attacker = Crypto.ephemeralPair()
        assertFailsWith<Exception> { Crypto.open(Crypto.agreed(attacker.private, seen.pub, Crypto.keyFromSecret(code)), Crypto.unhex(seen.boxed)) }
        // El equipo de verdad sí la abre.
        val key = Crypto.open(Crypto.agreed(mine.private, seen.pub, Crypto.keyFromSecret(code)), Crypto.unhex(seen.boxed))
        assertEquals(32, key.size)
    }

    @Test
    fun equiposDeAntesSeSiguenUniendo() = principal { r, server, port ->
        // Un equipo con una versión de antes (sin llave pública): se une como siempre.
        val code = server.pairCode.value.code
        val raw = rawPair(port, code, PairRequest("equipo-viejo", "Caja vieja", "Prueba"))
        val resp = json.decodeFromString(PairResponse.serializer(), String(Crypto.open(Crypto.keyFromSecret(code), raw)))
        assertEquals(64, resp.keyHex.length)
        // Y uno al día, con el cliente normal, recibe su llave.
        val p = SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, PairRequest("equipo-nuevo", "Caja 3", "Prueba"))
        assertEquals(64, p.keyHex.length)
        assertEquals(p.keyHex, r.db.syncQueries.deviceGet("equipo-nuevo").executeAsOne().keyHex)
    }

    @Test
    fun elCodigoNoSePuedeAdivinarProbando() = principal { _, server, port ->
        val first = server.pairCode.value.code
        val wrong = ((first.toInt() + 1) % 1_000_000).toString().padStart(6, '0')
        repeat(SyncServer.PAIR_FAILS_PER_CODE) {
            assertFailsWith<HttpStatusException> { rawPair(port, wrong, PairRequest("intruso", "X", "X")) }
        }
        assertNotEquals(first, server.pairCode.value.code, "a los 5 fallos el código cambia")
        // Y a los 20 intentos en un minuto ya ni se revisa.
        var limited = false
        repeat(SyncServer.PAIR_TRIES_PER_MINUTE) {
            try { rawPair(port, wrong, PairRequest("intruso", "X", "X")) } catch (e: HttpStatusException) { if (e.code == 429) limited = true }
        }
        assertTrue(limited, "demasiados intentos por minuto")
        val e = assertFailsWith<IOException> { SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, PairRequest("bueno", "Caja", "X")) }
        assertTrue(e.message.orEmpty().contains("Espera un minuto"))
    }

    @Test
    fun unEquipoQuitadoNoVuelveConSoloUnCodigo() = principal { r, server, port ->
        SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, PairRequest("caja-2", "Caja 2", "Prueba"))
        server.revoke("caja-2")
        val e = assertFailsWith<IOException> { SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, PairRequest("caja-2", "Caja 2", "Prueba")) }
        assertTrue(e.message.orEmpty().contains("quítalo de la lista"), e.message)
        assertEquals(1L, r.db.syncQueries.deviceGet("caja-2").executeAsOne().revoked, "sigue sin acceso")
        // Si el dueño lo quita de la lista, se puede unir de nuevo.
        server.forget("caja-2")
        SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, PairRequest("caja-2", "Caja 2", "Prueba"))
        assertEquals(0L, r.db.syncQueries.deviceGet("caja-2").executeAsOne().revoked)
    }

    @Test
    fun laVentaSinConexionSoloEsDeQuienEntroEnEseEquipo() = principal { r, server, port ->
        val admin = r.saveUser(null, "Bladimir", "2468", Roles.ADMIN, true)
        val luisa = r.saveUser(null, "Luisa", "1357", Roles.CASHIER, true)
        val d = dir("caja")
        Repository(ServerLikePlatform(d)).apply { metaPut("role", "client"); close() }
        val phone = Repository(ServerLikePlatform(d))
        val pair = SyncClient.pair("127.0.0.1", port, server.pairCode.value.code, PairRequest(phone.deviceId, "Caja 2", "Prueba"))
        phone.metaPut("epoch", pair.epoch)
        val net = SyncClient(phone, "127.0.0.1", port, Crypto.unhex(pair.keyHex))
        phone.remote = net
        try {
            net.pull()
            assertFalse(SellerCheck.trusted(r, phone.deviceId, luisa), "Luisa nunca entró en esta caja")
            phone.currentUser.value = phone.db.appUserQueries.selectById(luisa).executeAsOne()
            assertTrue(net.loginUser(luisa, "1357"))
            assertTrue(SellerCheck.trusted(r, phone.deviceId, luisa), "entró con su PIN: sus ventas sin conexión son suyas")
            assertFalse(SellerCheck.trusted(r, phone.deviceId, admin), "el administrador no entró aquí")
            assertFalse(SellerCheck.trusted(r, "otro-equipo", luisa), "solo en el equipo donde entró")
            assertFalse(SellerCheck.trusted(r, phone.deviceId, luisa, com.vitrinapos.data.Time.now() + SellerCheck.WINDOW_MS + 60_000), "vence a los 30 días")
        } finally { net.stop(); phone.close() }
    }
}
