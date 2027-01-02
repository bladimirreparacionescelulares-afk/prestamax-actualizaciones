package com.vitrinapos

import com.vitrinapos.data.AppSettings
import com.vitrinapos.data.BusinessSettings
import com.vitrinapos.data.OperationSettings
import com.vitrinapos.data.ScaleLabelSettings
import com.vitrinapos.data.ServiceSettings
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * La configuración en grupos (ver AppSettings): ningún método pasa el límite de parámetros de la JVM (con un campo de más,
 * la app no abría: ClassFormatError) y cada campo nuevo tiene todas sus partes (lectura, copy, toMap y fromMap).
 */
class GruposDeAjustesTest {
    private val groups = listOf(BusinessSettings::class.java, ServiceSettings::class.java, ScaleLabelSettings::class.java, OperationSettings::class.java)

    /** Los campos guardados de un grupo, en orden (los de su constructor). */
    private fun fields(c: Class<*>) = c.declaredFields.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }

    /** "Espacios" de parámetros de un método o constructor: los long y double ocupan 2; si no es static, `this` ocupa 1. */
    private fun slots(params: Array<Class<*>>, static: Boolean): Int =
        params.map { p -> if (p == Long::class.javaPrimitiveType || p == Double::class.javaPrimitiveType) 2 else 1 }.sum() + if (static) 0 else 1

    @Test
    fun ningunMetodoPasaElLimiteDeLaJvm() {
        // Cargar las clases ya falla (ClassFormatError) si un método pasa de 255; se avisa antes, con espacio de sobra.
        val limit = 230
        for (c in groups + AppSettings::class.java) {
            val all = c.declaredMethods.map { it.name to slots(it.parameterTypes, Modifier.isStatic(it.modifiers)) } +
                c.declaredConstructors.map { "constructor" to slots(it.parameterTypes, false) }
            val (name, used) = all.maxBy { it.second }
            assertTrue(used <= limit, "${c.simpleName}.$name usa $used de 255 espacios de parámetros: el grupo está casi lleno, " +
                "pon los ajustes nuevos en otro grupo (o crea uno nuevo, como los de Settings.kt)")
        }
    }

    @Test
    fun cadaCampoTieneTodasSusPartes() {
        val names = groups.flatMap { g -> fields(g).map { it.name } }
        assertEquals(names.size, names.toSet().size, "un campo está en dos grupos")
        // toMap guarda cada campo con su nombre, y nada más.
        assertEquals(names.toSet(), AppSettings().toMap().keys, "toMap no tiene los mismos campos que los grupos")
        // Cada campo se lee como siempre (settings.x).
        val getters = AppSettings::class.java.methods.map { it.name }.toSet()
        for (n in names) assertTrue("get" + n.replaceFirstChar { it.uppercase() } in getters, "falta `val $n get() = …` en AppSettings")
        // Cada grupo tiene su copy en AppSettings, con todos sus campos en el mismo orden.
        val copies = AppSettings::class.java.methods.filter { it.name == "copy" }.map { it.parameterTypes.toList() }
        for (g in groups) {
            val types = fields(g).map { it.type }
            assertTrue(types in copies, "el copy de ${g.simpleName} en AppSettings no tiene todos sus campos (o no en el mismo orden)")
        }
    }

    @Test
    fun fromMapLeeCadaCampo() {
        // Un mapa que anota cada clave que se le pide: fromMap tiene que pedir todas las que guarda toMap.
        val asked = mutableSetOf<String>()
        val spy = object : AbstractMap<String, String>() {
            override val entries: Set<Map.Entry<String, String>> get() = emptySet()
            override fun get(key: String): String? { asked += key; return null }
            override fun containsKey(key: String): Boolean { asked += key; return false }
        }
        AppSettings.fromMap(spy)
        val missing = AppSettings().toMap().keys - asked
        assertTrue(missing.isEmpty(), "fromMap no lee: $missing (falta su línea en fromMap)")
        // Lo guardado vuelve igual, y la igualdad es por los valores (como en la data class de antes).
        val s = AppSettings().copy(businessName = "Colmado La Esquina", taxRate = 16.0).copy(spaRooms = "Sala A")
            .copy(liveScaleTare = 0.25, labelW = 40f).copy(deliveryFee = 15_000, ordersOn = true)
        assertEquals(s, AppSettings.fromMap(s.toMap()))
        assertEquals(s.hashCode(), AppSettings.fromMap(s.toMap()).hashCode())
        assertNotEquals(s, s.copy(spaRooms = "Sala B"))
        assertEquals(s, s.copy(spaRooms = "Sala B").copy(spaRooms = "Sala A"))
        assertTrue(s.copy() == s && AppSettings() == AppSettings())
    }
}
