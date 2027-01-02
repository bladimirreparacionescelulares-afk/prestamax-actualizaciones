package com.vitrinapos.server

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Verificación en dos pasos con una app de códigos (Google Authenticator, Microsoft Authenticator…): RFC 6238, 6 números
 * cada 30 segundos con HMAC-SHA1 (lo que esas apps entienden). La clave se guarda cifrada con la MASTER_KEY.
 */
object Totp {
    const val STEP_MS = 30_000L
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** Clave nueva de 20 bytes (160 bits), en base32 como la escriben las apps. */
    fun newSecret(): String = base32(Secure.bytes(20))

    fun base32(data: ByteArray): String {
        val out = StringBuilder()
        var buffer = 0; var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xff); bits += 8
            while (bits >= 5) { out.append(ALPHABET[(buffer shr (bits - 5)) and 31]); bits -= 5 }
        }
        if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    fun unbase32(s: String): ByteArray {
        val clean = s.uppercase().filter { it in ALPHABET }
        val out = java.io.ByteArrayOutputStream()
        var buffer = 0; var bits = 0
        for (ch in clean) {
            buffer = (buffer shl 5) or ALPHABET.indexOf(ch); bits += 5
            if (bits >= 8) { out.write((buffer shr (bits - 8)) and 0xff); bits -= 8 }
        }
        return out.toByteArray()
    }

    /** El código de 6 números de un paso de 30 segundos. */
    fun code(secret: String, step: Long): String {
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(unbase32(secret), "HmacSHA1")) }
        val h = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array())
        val o = h[h.size - 1].toInt() and 0xf
        val n = ((h[o].toInt() and 0x7f) shl 24) or ((h[o + 1].toInt() and 0xff) shl 16) or ((h[o + 2].toInt() and 0xff) shl 8) or (h[o + 3].toInt() and 0xff)
        return (n % 1_000_000).toString().padStart(6, '0')
    }

    /**
     * El paso del código si es bueno (acepta el de antes y el de después por si el reloj del celular va un poco
     * desfasado), o null. Un paso igual o anterior a [lastStep] ya se usó: no se acepta dos veces el mismo código.
     */
    fun verify(secret: String, input: String, now: Long = System.currentTimeMillis(), lastStep: Long = -1): Long? {
        val typed = input.filter { it.isDigit() }
        if (typed.length != 6) return null
        val current = now / STEP_MS
        var found: Long? = null
        for (step in (current - 1)..(current + 1)) {
            // Se revisan los tres siempre (mismo tiempo de respuesta).
            if (Secure.same(code(secret, step), typed) && step > lastStep && found == null) found = step
        }
        return found
    }

    /** Lo que lleva el QR: la app lo lee y guarda "Vitrina POS (correo)". */
    fun uri(secret: String, email: String): String {
        fun enc(s: String) = java.net.URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
        return "otpauth://totp/${enc("Vitrina POS")}:${enc(email)}?secret=$secret&issuer=${enc("Vitrina POS")}&algorithm=SHA1&digits=6&period=30"
    }

    /** La clave para escribirla a mano, en grupos de 4: "JBSW Y3DP …". */
    fun spaced(secret: String) = secret.chunked(4).joinToString(" ")
}

/** Códigos de respaldo: 10 de "XXXX-XXXX" sin letras que se confunden (0/O, 1/I/L); se guardan solo como huella. */
object CodigosRespaldo {
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    const val COUNT = 10

    private val random = java.security.SecureRandom()

    fun generate(n: Int = COUNT): List<String> = List(n) {
        val raw = (1..8).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")
        raw.take(4) + "-" + raw.drop(4)
    }

    /** Como lo escriba (con o sin guion, en minúsculas, con espacios) cuenta igual. */
    fun normalize(input: String) = input.uppercase().filter { it in ALPHABET }

    fun hash(accountId: Long, code: String) = Secure.sha256("respaldo|$accountId|${normalize(code)}")
}
