package com.vitrinapos

import app.cash.sqldelight.db.SqlDriver
import com.vitrinapos.data.DataGuard
import com.vitrinapos.data.DbPeek
import com.vitrinapos.data.LocalMinVersion
import com.vitrinapos.data.MinVersion
import com.vitrinapos.data.NewerDataException
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.data.Updater
import com.vitrinapos.data.peekSqliteFile
import com.vitrinapos.db.VitrinaDb
import com.vitrinapos.net.MinVersionInfo
import com.vitrinapos.platform.CorePlatform
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Como la app (Windows/Mac): revisa la base antes de abrirla y anota su versión. Cuenta cuántas veces se creó el controlador. */
class GuardedPlatform(override val dataDir: File) : CorePlatform {
    override val platformName = "Windows"
    override val defaultDeviceName = "Caja"
    override fun setNetworkActive(active: Boolean) {}
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val databaseFile = File(dataDir, "vitrina.db")
    var drivers = 0
    override fun createDriver(): SqlDriver {
        drivers++
        return com.vitrinapos.data.pooledSqlite("jdbc:sqlite:${databaseFile.path}", Properties().apply { put("journal_mode", "WAL"); put("busy_timeout", "8000") }, VitrinaDb.Schema)
    }
    override val guardsAppVersion = true
    override fun peekDatabase(file: File) = peekSqliteFile(file)
    override fun saveCompressedJpeg(src: File, dest: File, maxSide: Int, quality: Int) = src.copyTo(dest, overwrite = true).exists()
    override fun protect(data: ByteArray) = data
    override fun unprotect(data: ByteArray) = data
}

/** Instalar una versión vieja encima de una nueva: los datos no se abren (ni se ponen al día ni se escriben). */
class VersionViejaTest {
    private fun platform() = GuardedPlatform(Files.createTempDirectory("vieja").toFile())
    private val newer = AppInfo.VERSION.split('.').let { "${it[0]}.${it[1].toInt() + 1}.0" }
    private val older = "1.43.0"

    private fun url(f: File) = "jdbc:sqlite:${f.path}"
    private fun sql(f: File, vararg statements: String) =
        DriverManager.getConnection(url(f)).use { c -> c.createStatement().use { st -> statements.forEach { st.execute(it) } } }
    private fun version(f: File): Long =
        DriverManager.getConnection(url(f)).use { c -> c.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { it.next(); it.getLong(1) } } }
    private fun meta(f: File, key: String): String? = DriverManager.getConnection(url(f)).use { c ->
        c.prepareStatement("SELECT content FROM meta WHERE key = ?").use { st -> st.setString(1, key); st.executeQuery().use { if (it.next()) it.getString(1) else null } }
    }
    private fun bytesAndMtime(f: File) = f.readBytes().toList() to f.lastModified()

    @Test
    fun anotaLaVersionMasNueva() {
        val p = platform()
        val r = Repository(p)
        assertEquals(AppInfo.VERSION, r.metaGet(DataGuard.MAX))
        assertEquals(AppInfo.VERSION, r.metaGet(DataGuard.LAST))
        assertNotNull(r.metaGet(DataGuard.LAST_AT)?.toLongOrNull())
        r.close()
        assertEquals(DbPeek(VitrinaDb.Schema.version, AppInfo.VERSION), peekSqliteFile(p.databaseFile))
        // La más nueva se queda aunque la abra después una igual: max(guardada, la que corre).
        val again = Repository(p)
        DataGuard.stamp(again, older)
        assertEquals(AppInfo.VERSION, again.metaGet(DataGuard.MAX))
        assertEquals(older, again.metaGet(DataGuard.LAST))
        again.close()
    }

    @Test
    fun unaVersionViejaNoAbreUnaBaseMarcadaMasNueva() {
        val p = platform()
        Repository(p).apply { metaPut(DataGuard.MAX, newer); metaPut("x", "1"); close() }
        val f = p.databaseFile
        val before = bytesAndMtime(f)
        p.drivers = 0
        val e = assertFailsWith<NewerDataException> { Repository(p) }
        assertEquals(newer, e.newer)
        assertEquals(AppInfo.VERSION, e.running)
        // Ni siquiera se creó el controlador (no se puso al día nada) y el archivo quedó igual.
        assertEquals(0, p.drivers)
        assertEquals(before, bytesAndMtime(f))
        assertEquals(newer, meta(f, DataGuard.MAX))
        assertTrue(!File(f.path + "-wal").exists() || File(f.path + "-wal").length() == 0L)
    }

    @Test
    fun esquemaMasNuevoSinMarcaSeRechazaAntesDeActualizar() {
        // Como si una versión de antes de esta protección hubiera puesto la base en un esquema que esta no conoce.
        val p = platform()
        val f = p.databaseFile
        sql(f, "CREATE TABLE meta (key TEXT NOT NULL PRIMARY KEY, content TEXT NOT NULL)", "CREATE TABLE cosaNueva (id INTEGER)",
            "PRAGMA user_version = ${VitrinaDb.Schema.version + 3}")
        val before = bytesAndMtime(f)
        val e = assertFailsWith<NewerDataException> { Repository(p) }
        assertNull(e.newer)
        assertEquals(0, p.drivers)
        assertEquals(before, bytesAndMtime(f))
        assertEquals(VitrinaDb.Schema.version + 3, version(f))
        // Sin la tabla meta (base muy vieja o de otro programa) tampoco falla la revisión.
        val g = platform().databaseFile
        sql(g, "CREATE TABLE otra (id INTEGER)", "PRAGMA user_version = ${VitrinaDb.Schema.version + 1}")
        assertEquals(DbPeek(VitrinaDb.Schema.version + 1, null), peekSqliteFile(g))
        // Si SQLite no la puede abrir, se lee la cabecera del archivo.
        assertEquals(VitrinaDb.Schema.version + 1, DataGuard.headerUserVersion(g))
    }

    @Test
    fun laVersionNuevaAbreUnaBaseViejaYLaPoneAlDia() {
        val p = platform()
        val f = p.databaseFile
        Repository(p).apply { metaPut(DataGuard.MAX, older); metaPut(DataGuard.LAST, older); close() }
        // Esquema viejo: se quita el último paso para que haya que ponerla al día.
        sql(f, "PRAGMA user_version = ${VitrinaDb.Schema.version - 1}")
        assertNull(DataGuard.verdict(peekSqliteFile(f)))
        val r = Repository(p)
        assertEquals(VitrinaDb.Schema.version, version(f))
        assertEquals(AppInfo.VERSION, r.metaGet(DataGuard.MAX))
        assertEquals(AppInfo.VERSION, r.metaGet(DataGuard.LAST))
        r.close()
    }

    @Test
    fun cambiarDeNegocioSigueFuncionando() {
        // Como "Cambiar de negocio" o "Cerrar sesión": la base se cierra y se borra, y se abre una nueva en el mismo lugar.
        val p = platform()
        val old = Repository(p)
        old.metaPut("x", "1")
        old.close()
        listOf("", "-wal", "-shm", "-journal").forEach { File(p.databaseFile.path + it).delete() }
        assertNull(old.metaGet("x")) // la base cerrada no da "no such table: meta"
        assertNull(peekSqliteFile(p.databaseFile))
        val fresh = Repository(p)
        assertEquals(AppInfo.VERSION, fresh.metaGet(DataGuard.MAX))
        assertNull(fresh.metaGet("x"))
        fresh.close()
        // Volver a abrir la misma base (entrar a la nube con el mismo archivo) también.
        Repository(p).apply { assertEquals(AppInfo.VERSION, metaGet(DataGuard.MAX)); close() }
    }

    @Test
    fun reglasDelVeredicto() {
        val s = VitrinaDb.Schema.version
        assertNull(DataGuard.verdict(null))
        assertNull(DataGuard.verdict(DbPeek(s, null)))
        assertNull(DataGuard.verdict(DbPeek(s, AppInfo.VERSION)))
        assertNull(DataGuard.verdict(DbPeek(s - 5, older)))
        assertNull(DataGuard.verdict(DbPeek(s, "basura")))
        assertEquals(newer, DataGuard.verdict(DbPeek(s, newer))?.newer)
        assertEquals("1.10.0", DataGuard.verdict(DbPeek(1, "1.10.0"), s, "1.9.5")?.newer)
        assertNotNull(DataGuard.verdict(DbPeek(s + 1, null)))
        // El servidor no revisa (sus bases las abre siempre la versión del servidor).
        assertTrue(!ServerLikePlatform(Files.createTempDirectory("srv").toFile()).guardsAppVersion)
    }

    @Test
    fun paginaDeDescargaDeCadaSistema() {
        assertEquals("https://api.facturaprord.online/sitio/descargar/windows", Updater.downloadPage("msi"))
        assertEquals("https://api.facturaprord.online/sitio/descargar/android", Updater.downloadPage("apk"))
        assertEquals("https://api.facturaprord.online/sitio/descargar/mac-apple", Updater.downloadPage("-Mac-Apple.dmg"))
        assertEquals("https://api.facturaprord.online/sitio/descargar/mac-intel", Updater.downloadPage("-Mac-Intel.dmg"))
        assertEquals("https://api.facturaprord.online/sitio#descargar", Updater.downloadPage(""))
    }

    @Test
    fun versionMinimaSinNubeGuardadaYSinInternet() {
        val r = Repository(platform())
        // Nunca preguntó (nunca tuvo internet): nada guardado, trabaja normal.
        assertNull(LocalMinVersion.cached(r))
        assertTrue(LocalMinVersion.due(r))
        assertEquals(null, LocalMinVersion.refresh(r) { throw IOException("sin internet") })
        assertEquals(MinVersion.Gate.OK, MinVersion.gate(LocalMinVersion.cached(r)))
        assertTrue(LocalMinVersion.due(r), "sin respuesta vuelve a preguntar en la próxima vuelta")
        // Con internet: se guarda.
        val info = MinVersionInfo(newer, Time.now() - 1_000, "Arreglo", newer)
        val now = Time.now()
        assertEquals(info, LocalMinVersion.refresh(r, now) { info })
        assertEquals(info, LocalMinVersion.cached(r))
        assertEquals(MinVersion.Gate.BLOCKED, MinVersion.gate(LocalMinVersion.cached(r)))
        assertTrue(!LocalMinVersion.due(r, now + 60_000))
        assertTrue(LocalMinVersion.due(r, now + LocalMinVersion.EVERY_MS))
        // Sin internet después: queda lo guardado.
        assertEquals(info, LocalMinVersion.refresh(r, now + LocalMinVersion.EVERY_MS) { throw IOException("sin internet") })
        // Quitaron el requisito en el panel: la página responde vacío y se borra lo guardado.
        assertNull(LocalMinVersion.refresh(r) { MinVersionInfo() })
        assertNull(LocalMinVersion.cached(r))
        r.close()
    }
}
