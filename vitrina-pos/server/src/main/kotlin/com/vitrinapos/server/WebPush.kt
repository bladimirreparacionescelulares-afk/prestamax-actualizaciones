package com.vitrinapos.server

import java.math.BigInteger
import java.net.URI
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Web Push sin servicios pagados ni librerías nuevas, solo con lo que trae Java:
 * - el contenido del aviso se cifra para ese celular (RFC 8291, "aes128gcm": ECDH P-256 + HKDF-SHA256 + AES-128-GCM), así el
 *   servicio de avisos (Google, Mozilla, Microsoft, Apple) lo lleva sin poder leerlo;
 * - el servidor se presenta con sus llaves VAPID (RFC 8292: un JWT firmado con ES256), las mismas siempre.
 */
object WebPush {
    private val random = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    fun b64url(b: ByteArray): String = b64.encodeToString(b)
    /** Acepta base64url o base64 normal, con o sin "=" (cada navegador lo da a su manera). */
    fun unb64(s: String): ByteArray = Base64.getUrlDecoder().decode(s.trim().replace('+', '-').replace('/', '_').trimEnd('='))

    private val params: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    }

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()

    private fun pad32(n: BigInteger): ByteArray {
        val b = n.toByteArray()
        return when {
            b.size == 32 -> b
            b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
            else -> ByteArray(32 - b.size) + b
        }
    }

    /** La llave pública como la usa Web Push: 65 bytes (0x04, X, Y). */
    fun rawPublic(k: ECPublicKey): ByteArray = byteArrayOf(4) + pad32(k.w.affineX) + pad32(k.w.affineY)
    fun rawPrivate(k: ECPrivateKey): ByteArray = pad32(k.s)

    /** ¿Es un punto de la curva P-256? (una llave mal hecha no llega al cálculo). */
    fun validPublic(raw: ByteArray): Boolean {
        if (raw.size != 65 || raw[0] != 4.toByte()) return false
        val p = (params.curve.field as java.security.spec.ECFieldFp).p
        val x = BigInteger(1, raw.copyOfRange(1, 33)); val y = BigInteger(1, raw.copyOfRange(33, 65))
        if (x >= p || y >= p) return false
        val right = x.pow(3).add(params.curve.a.multiply(x)).add(params.curve.b).mod(p)
        return y.pow(2).mod(p) == right
    }

    fun publicKey(raw: ByteArray): ECPublicKey {
        require(validPublic(raw)) { "Llave pública inválida" }
        val point = ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65)))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params)) as ECPublicKey
    }

    fun privateKey(raw: ByteArray): ECPrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(ECPrivateKeySpec(BigInteger(1, raw), params)) as ECPrivateKey

    private fun hmac(key: ByteArray, vararg data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); data.forEach { update(it) }; doFinal() }

    private fun ecdh(priv: ECPrivateKey, pub: ECPublicKey): ByteArray =
        KeyAgreement.getInstance("ECDH").run { init(priv); doPhase(pub, true); generateSecret() }

    /**
     * Cifra [plain] para el celular con llave pública [uaPublic] (65 bytes) y secreto [authSecret] (16 bytes): devuelve el
     * cuerpo que se manda con "Content-Encoding: aes128gcm" (cabecera con la sal, el tamaño del registro y la llave del
     * servidor de este envío, y después el contenido cifrado). [asKeys] y [salt] cambian en cada envío (las pruebas los fijan).
     */
    fun encrypt(plain: ByteArray, uaPublic: ByteArray, authSecret: ByteArray, asKeys: KeyPair = newKeyPair(), salt: ByteArray = ByteArray(16).also(random::nextBytes), rs: Int = 4096): ByteArray {
        require(authSecret.size == 16) { "Secreto inválido" }
        require(salt.size == 16)
        require(plain.size + 17 <= rs) { "El aviso es demasiado largo" }
        val asPublic = rawPublic(asKeys.public as ECPublicKey)
        val secret = ecdh(asKeys.private as ECPrivateKey, publicKey(uaPublic))
        // HKDF (extraer y expandir), como en la sección 3.4 del RFC 8291.
        val prkKey = hmac(authSecret, secret)
        val ikm = hmac(prkKey, "WebPush: info".toByteArray() + byteArrayOf(0) + uaPublic + asPublic, byteArrayOf(1))
        val prk = hmac(salt, ikm)
        val cek = hmac(prk, "Content-Encoding: aes128gcm".toByteArray() + byteArrayOf(0), byteArrayOf(1)).copyOf(16)
        val nonce = hmac(prk, "Content-Encoding: nonce".toByteArray() + byteArrayOf(0), byteArrayOf(1)).copyOf(12)
        // Un solo registro: el contenido y el 0x02 que dice "es el último".
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce)) }
        val body = cipher.doFinal(plain + byteArrayOf(2))
        val header = salt + byteArrayOf((rs ushr 24).toByte(), (rs ushr 16).toByte(), (rs ushr 8).toByte(), rs.toByte()) + byteArrayOf(asPublic.size.toByte()) + asPublic
        return header + body
    }

    /** Lo contrario de [encrypt], con la llave privada del celular (solo para las pruebas). */
    fun decrypt(msg: ByteArray, uaKeys: KeyPair, authSecret: ByteArray): ByteArray {
        val salt = msg.copyOfRange(0, 16)
        val idLen = msg[20].toInt() and 0xff
        val asPublic = msg.copyOfRange(21, 21 + idLen)
        val uaPublic = rawPublic(uaKeys.public as ECPublicKey)
        val secret = ecdh(uaKeys.private as ECPrivateKey, publicKey(asPublic))
        val prkKey = hmac(authSecret, secret)
        val ikm = hmac(prkKey, "WebPush: info".toByteArray() + byteArrayOf(0) + uaPublic + asPublic, byteArrayOf(1))
        val prk = hmac(salt, ikm)
        val cek = hmac(prk, "Content-Encoding: aes128gcm".toByteArray() + byteArrayOf(0), byteArrayOf(1)).copyOf(16)
        val nonce = hmac(prk, "Content-Encoding: nonce".toByteArray() + byteArrayOf(0), byteArrayOf(1)).copyOf(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce)) }
        val out = cipher.doFinal(msg.copyOfRange(21 + idLen, msg.size))
        val end = out.indexOfLast { it != 0.toByte() }
        require(end >= 0 && out[end] == 2.toByte()) { "Relleno inválido" }
        return out.copyOf(end)
    }

    /** "https://fcm.googleapis.com" de la dirección del celular (el "aud" del JWT). */
    fun audience(endpoint: String): String = URI(endpoint).let { "${it.scheme}://${it.host}" }

    /** El JWT de VAPID (ES256): para [audience], vence en [exp] (segundos) y dice quién manda ([subject]: https:… o mailto:…). */
    fun vapidJwt(audience: String, subject: String, exp: Long, key: ECPrivateKey): String {
        val header = b64url("""{"typ":"JWT","alg":"ES256"}""".toByteArray())
        val claims = b64url("""{"aud":"${audience.replace("\"", "")}","exp":$exp,"sub":"${subject.replace("\"", "")}"}""".toByteArray())
        val signing = "$header.$claims"
        // P1363: la firma como R||S (64 bytes), que es lo que pide JWT (no el DER de siempre).
        val sig = Signature.getInstance("SHA256withECDSAinP1363Format").run { initSign(key); update(signing.toByteArray()); sign() }
        return "$signing.${b64url(sig)}"
    }

    /** Revisa un JWT ES256 con la llave pública (las pruebas). */
    fun verifyJwt(jwt: String, key: ECPublicKey): Boolean {
        val parts = jwt.split('.')
        if (parts.size != 3) return false
        return Signature.getInstance("SHA256withECDSAinP1363Format").run { initVerify(key); update("${parts[0]}.${parts[1]}".toByteArray()); verify(unb64(parts[2])) }
    }

    /**
     * Solo los servicios de avisos conocidos (nunca una dirección cualquiera: el servidor no llama adonde le digan).
     * Chrome, Edge (en Android), Samsung y Opera usan el de Google; Firefox el de Mozilla; Edge en Windows el de Microsoft;
     * Safari (iPhone y Mac) el de Apple.
     */
    fun allowedEndpoint(endpoint: String): Boolean {
        if (endpoint.length > 1_000) return false
        val u = runCatching { URI(endpoint) }.getOrNull() ?: return false
        val host = u.host?.lowercase() ?: return false
        if (u.scheme != "https" || u.rawUserInfo != null || (u.port != -1 && u.port != 443) || u.rawPath.isNullOrEmpty()) return false
        return host == "fcm.googleapis.com" || host == "updates.push.services.mozilla.com" || host == "web.push.apple.com" ||
            (host.endsWith(".notify.windows.com") && host.length > ".notify.windows.com".length && host.removeSuffix(".notify.windows.com").all { it.isLetterOrDigit() || it == '-' })
    }
}
