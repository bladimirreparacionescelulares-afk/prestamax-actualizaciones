package com.vitrinapos.server

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object Secure {
    private val random = SecureRandom()
    private val b64 = Base64.getUrlEncoder().withoutPadding()
    private val b64d = Base64.getUrlDecoder()

    fun bytes(n: Int) = ByteArray(n).also { random.nextBytes(it) }
    fun token(n: Int = 32): String = b64.encodeToString(bytes(n))
    fun digits(n: Int) = (1..n).map { random.nextInt(10) }.joinToString("")
    fun code(n: Int) = (1..n).map { "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"[random.nextInt(36)] }.joinToString("")
    fun sha256(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Comparación en tiempo constante. */
    fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    // ---------- Contraseñas (PBKDF2-SHA256 con sal) ----------
    private const val ITER = 310_000

    fun hashPassword(pw: String): String {
        val salt = bytes(16)
        return "pbkdf2$$ITER$${b64.encodeToString(salt)}$${b64.encodeToString(pbkdf2(pw, salt, ITER))}"
    }

    fun checkPassword(stored: String, pw: String): Boolean {
        val p = stored.split('$')
        if (p.size != 4 || p[0] != "pbkdf2") return false
        val hash = pbkdf2(pw, b64d.decode(p[2]), p[1].toInt())
        return MessageDigest.isEqual(hash, b64d.decode(p[3]))
    }

    private fun pbkdf2(pw: String, salt: ByteArray, iter: Int): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pw.toCharArray(), salt, iter, 256)).encoded

    /** Reglas mínimas de una contraseña de cuenta. Devuelve el problema o null. */
    /** [min]: 10 para las cuentas de los dueños (maqueta S1); 8 para los clientes de Vitrina Pedidos. */
    fun passwordProblem(pw: String, min: Int = 10): String? = when {
        pw.length < min -> "La contraseña lleva al menos $min caracteres"
        pw.length > 128 -> "La contraseña es demasiado larga"
        pw.all { it.isDigit() } || pw.all { it.isLetter() } -> "Usa letras y números"
        isCommon(pw) -> "Esa contraseña es muy conocida y fácil de adivinar. Escoge otra."
        else -> null
    }

    /** Contraseñas que se prueban primero en los ataques (las más usadas, en inglés y en español) y las hechas en serie. */
    private val COMMON_WORDS = listOf(
        "password", "passw0rd", "contrasena", "contraseña", "clave", "qwerty", "qwertyuiop", "asdfgh", "zxcvbn", "abc", "abcd", "abcde",
        "abcdef", "admin", "administrador", "root", "user", "usuario", "welcome", "bienvenido", "letmein", "iloveyou", "teamo", "tequiero",
        "dragon", "monkey", "master", "login", "hola", "holamundo", "secret", "secreto", "test", "prueba", "demo", "vitrina", "vitrinapos",
        "dominicana", "republica", "santodomingo", "santiago", "colmado", "tienda", "negocio", "celular", "football", "baseball", "pelota",
        "princesa", "princess", "sunshine", "shadow", "superman", "batman", "pokemon", "starwars", "samsung", "iphone", "google", "facebook",
        "whatsapp", "instagram", "dios", "jesus", "jesucristo", "maria", "amor", "familia", "mama", "papa", "bebe",
    )

    fun isCommon(pw: String): Boolean {
        val raw = pw.lowercase()
        val distinct = raw.toSet().size
        if (distinct <= 3 || (distinct <= 4 && raw.length <= 10)) return true // aaaaaaa1, 1212abab…
        // Palabra conocida + números o signos al principio o al final (password1, Vitrina2026!, P@ssw0rd…).
        val word = Regex("^[^a-zñ]*([a-zñ]+)[^a-zñ]*$")
        if (word.find(raw)?.groupValues?.get(1)?.let { it in COMMON_WORDS } == true) return true
        // Con letras cambiadas por signos o números adentro: p@ssw0rd1 → password.
        val middle = raw.trim { it.isDigit() || it in "!#.*_-?¡¿+&%" }
        val leet = middle.replace('@', 'a').replace('$', 's').replace('0', 'o').replace('3', 'e').replace('1', 'i').replace('4', 'a')
        if (leet in COMMON_WORDS) return true
        val letters = raw.filter { it.isLetter() }
        val rest = raw.filterNot { it.isLetter() }
        // Puras series: 12345678a, a1234567, abc12345, 1q2w3e4r, qwerty123…
        val seqs = listOf("0123456789", "9876543210", "abcdefghijklmnopqrstuvwxyz", "qwertyuiop", "asdfghjkl", "zxcvbnm")
        fun serial(t: String) = t.length <= 1 || seqs.any { it.contains(t) }
        if (letters.isNotEmpty() && rest.isNotEmpty() && serial(letters) && serial(rest)) return true
        if (raw in setOf("1q2w3e4r", "1q2w3e4r5t", "q1w2e3r4", "q1w2e3r4t5", "1qaz2wsx", "zaq12wsx", "a1b2c3d4", "a1b2c3d4e5")) return true
        return false
    }

    // ---------- Fichas firmadas (sesiones) ----------
    private val json = Json { ignoreUnknownKeys = true }

    fun sign(secret: ByteArray, claims: Claims): String {
        val body = b64.encodeToString(json.encodeToString(Claims.serializer(), claims).toByteArray())
        return body + "." + b64.encodeToString(hmac(secret, body))
    }

    /** Devuelve los datos de la ficha si la firma es válida y no ha vencido. */
    fun verify(secret: ByteArray, token: String, now: Long = System.currentTimeMillis()): Claims? {
        val dot = token.indexOf('.')
        if (dot <= 0) return null
        val body = token.substring(0, dot)
        val sig = runCatching { b64d.decode(token.substring(dot + 1)) }.getOrNull() ?: return null
        if (!MessageDigest.isEqual(sig, hmac(secret, body))) return null
        val c = runCatching { json.decodeFromString(Claims.serializer(), String(b64d.decode(body))) }.getOrNull() ?: return null
        return c.takeIf { it.exp > now }
    }

    private fun hmac(secret: ByteArray, s: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }.doFinal(s.toByteArray())
}

/**
 * Datos de una ficha de sesión. [kind]: "eq" = equipo autorizado (1 hora), "us" = usuario que entró con su PIN
 * en ese equipo (8 horas), "dueño" = el dueño con su correo (para administrar equipos).
 */
@Serializable
data class Claims(val kind: String, val business: Long, val device: String = "", val user: Long = 0, val account: Long = 0, val exp: Long)
