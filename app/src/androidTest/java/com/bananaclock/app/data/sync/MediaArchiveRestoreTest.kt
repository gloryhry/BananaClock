package com.bananaclock.app.data.sync

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.util.Base64
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bananaclock.app.data.local.BananaClockDatabase
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.data.local.entity.TodoCollectionEntity
import com.bananaclock.app.data.preferences.WebDavCredentialStore
import com.bananaclock.app.data.repository.LocalMediaResolver
import com.bananaclock.app.service.LockScheduleCoordinator
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.UUID
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated Room databases and files roots: device B cannot resolve A's private paths. */
@RunWith(AndroidJUnit4::class)
class MediaArchiveRestoreTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = Files.createTempDirectory(app.cacheDir.toPath(), "restore-test-").toFile()
    private val a = Device("a")
    private var b = Device("b")
    private val zip = File(root, "backup.zip")
    private val uri = Uri.fromFile(zip)

    private inner class Device(name: String) {
        val directory = File(root, name).apply { mkdirs() }
        val context = object : ContextWrapper(app) {
            override fun getFilesDir() = directory
            override fun getNoBackupFilesDir() = File(directory, "no-backup")
        }
        val databaseName = "${root.name}-$name.db"
        val db = Room.databaseBuilder(app, BananaClockDatabase::class.java, databaseName).build()
        val dao = db.customMediaDao()
        val resolver = LocalMediaResolver(context, dao)
        val local = LocalBackupManager(db, context, LockScheduleCoordinator(db.lockScheduleDao(), app))
        val manager = PortableBackupManager(context, local, dao, resolver)
        fun dav(client: OkHttpClient) = WebDavSyncAdapter(client, local, manager, WebDavCredentialStore(app))

        suspend fun seed() {
            val image = File(resolver.directory("IMAGE").apply { mkdirs() }, "source.png")
            image.outputStream().use { Bitmap.createBitmap(12, 7, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }
            val audio = File(resolver.directory("AUDIO").apply { mkdirs() }, "source.wav")
            // One second of mono, 8 kHz PCM silence.
            audio.writeBytes(ByteBuffer.allocate(16044).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray()); putInt(16036); put("WAVEfmt ".toByteArray()); putInt(16)
                putShort(1); putShort(1); putInt(8000); putInt(16000); putShort(2); putShort(16)
                put("data".toByteArray()); putInt(16000)
            }.array())
            val first = CustomMediaAssetEntity("photo", "IMAGE", image.name, image.path, updatedAt = 5)
            dao.upsertAll(listOf(first, first.copy(id = "alias"), CustomMediaAssetEntity("sound", "AUDIO", audio.name, audio.path, 1000, updatedAt = 8)))
            db.todoCollectionDao().upsert(TodoCollectionEntity(id = "c", name = "阅读", backgroundPosterKey = "custom:photo"))
        }
    }

    @After fun clean() {
        a.db.close(); b.db.close()
        app.deleteDatabase(a.databaseName); app.deleteDatabase(b.databaseName)
        root.deleteRecursively()
    }

    private suspend fun assertRestored() {
        val received = b.dao.getAllRaw().associateBy { it.id }
        assertEquals(3, received.size)
        for (original in a.dao.getAllRaw()) {
            val copy = requireNotNull(b.resolver.privateCopy(received.getValue(original.id)))
            assertTrue(copy.canonicalFile.toPath().startsWith(b.directory.canonicalFile.toPath()))
            assertFalse(copy.canonicalFile.toPath().startsWith(a.directory.canonicalFile.toPath()))
            assertArrayEquals(File(original.localFilePath).readBytes(), copy.readBytes())
        }
        val key = b.db.todoCollectionDao().get("c")!!.backgroundPosterKey
        assertEquals("custom:photo", key)
        val photo = received.getValue(key!!.removePrefix("custom:"))
        assertEquals(photo.localFilePath, received.getValue("alias").localFilePath)
        assertEquals(12, BitmapFactory.decodeFile(photo.localFilePath).width)
        val player = MediaPlayer()
        try {
            player.setDataSource(received.getValue("sound").localFilePath)
            player.prepare(); assertTrue(player.duration > 0); player.start(); assertTrue(player.isPlaying)
        } finally { player.release() }
    }

    @Test fun freshInstallRestoresPlayableBytesAndLogicalKeysIdempotently() = runBlocking {
        a.seed(); a.manager.exportArchive(uri)
        b.manager.importArchive(uri); assertRestored()
        val first = b.dao.getAllRaw().toSet()
        b.manager.importArchive(uri)
        b.db.close()
        b = Device("b")
        b.manager.cleanInterruptedTransfers()
        assertEquals(first, b.dao.getAllRaw().toSet()); assertRestored()
        val shared = File(first.first { it.id == "photo" }.localFilePath)
        b.dao.softDelete("alias", 20)
        b.manager.importArchive(uri)
        assertTrue(b.dao.getAllRaw().first { it.id == "alias" }.isDeleted)
        assertTrue(shared.exists())
        assertTrue(shared.delete())
        b.manager.importArchive(uri)
        assertNotNull(b.resolver.privateCopy(b.dao.getAllRaw().first { it.id == "photo" }))
    }

    @Test fun invalidArchiveAndInterruptedInstallPreserveExistingData() = runBlocking {
        a.seed(); a.manager.exportArchive(uri)
        val original = TodoCollectionEntity(id = "original", name = "本机")
        b.db.todoCollectionDao().upsert(original)
        val orphan = File(b.resolver.directory("IMAGE").apply { mkdirs() }, "restored-${UUID.randomUUID()}.bin")
        orphan.writeText("uncommitted"); b.manager.cleanInterruptedTransfers(); assertFalse(orphan.exists())
        val bad = zip.readBytes().dropLast(8).toByteArray(); zip.writeBytes(bad)
        assertTrue(runCatching { b.manager.importArchive(uri) }.isFailure)
        assertTrue(b.dao.getAllRaw().isEmpty())
        assertEquals(listOf(original), b.db.todoCollectionDao().getAllRaw())
        assertTrue(b.context.noBackupFilesDir.walk().none { it.isFile })
    }

    @Test fun concurrentLocalEditForcesRoomRollbackAndUnlinksOnlyNewFiles() = runBlocking {
        a.seed(); a.manager.exportArchive(uri)
        b.manager.withStaging { staging ->
            val (snapshot, files) = MediaArchive.read(zip, staging)
            val prepared = b.manager.prepare(snapshot, staging)
            b.manager.verify(prepared, files)
            val concurrent = CustomMediaAssetEntity("late", "IMAGE", "unrelated", "", isDeleted = true)
            b.dao.upsert(concurrent)
            assertTrue(runCatching { b.manager.apply(prepared, files) }.exceptionOrNull() is MediaChangedException)
            assertEquals(listOf(concurrent), b.dao.getAllRaw())
            assertTrue(b.db.todoCollectionDao().getAllRaw().isEmpty())
            assertTrue(File(b.directory, "media").walk().none { it.isFile })
        }
    }

    @Test fun failedSecondInstallRemovesNewFilesAndLeavesUnrelatedFilesIntact() = runBlocking {
        a.seed(); a.manager.exportArchive(uri)
        // Make the audio directory unavailable after the first (image) object is moved.
        val obstruction = File(b.directory, "media/audio")
        obstruction.parentFile!!.mkdirs()
        obstruction.writeText("unrelated")
        val failure = runCatching { b.manager.importArchive(uri) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("unrelated", obstruction.readText())
        assertTrue(b.resolver.directory("IMAGE").listFiles()!!.isEmpty())
        assertTrue(b.dao.getAllRaw().isEmpty())
        assertTrue(b.db.todoCollectionDao().getAllRaw().isEmpty())
        assertTrue(b.context.noBackupFilesDir.walk().none { it.isFile })
    }

    @Test fun missingLocalOriginalCannotProduceAnIncompleteBackup() = runBlocking {
        a.seed()
        val sound = a.dao.getAllRaw().single { it.type == "AUDIO" }
        assertTrue(File(sound.localFilePath).delete())
        assertTrue(runCatching { a.manager.exportArchive(uri) }.isFailure)
        assertFalse(zip.exists())
        assertTrue(a.context.noBackupFilesDir.walk().none { it.isFile })
        assertEquals(3, a.dao.getAllRaw().size)
    }

    @Test fun validHashButWrongMediaTypeCannotCommitBusinessRows() = runBlocking {
        a.seed(); a.manager.exportArchive(uri)
        a.manager.withStaging { staging ->
            val (original, files) = MediaArchive.read(zip, staging)
            val wrong = original.copy(media = original.media.map { if (it.type == "AUDIO") it.copy(type = "IMAGE") else it })
            MediaArchive.write(zip, wrong, files)
        }
        assertTrue(runCatching { b.manager.importArchive(uri) }.isFailure)
        assertTrue(b.db.todoCollectionDao().getAllRaw().isEmpty())
        assertTrue(b.dao.getAllRaw().isEmpty())
    }

    /** Optional: an isolated HTTPS DAV server on the emulator host, with a test-only pinned CA. */
    @Test fun twoPrivateStoresMigrateThroughHttpsWebDav() = runBlocking {
        val certificate = InstrumentationRegistry.getArguments().getString("mediaDavCertificate")
        assumeNotNull(certificate)
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(Base64.decode(certificate, Base64.URL_SAFE).inputStream())
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null); setCertificateEntry("test", cert) })
        }.trustManagers.filterIsInstance<X509TrustManager>().single()
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val client = OkHttpClient.Builder().sslSocketFactory(ssl.socketFactory, trust).build()
        val path = "/test-${UUID.randomUUID()}/"
        val url = "https://10.0.2.2:18443/"
        val first = a.dav(client); val second = b.dav(client)
        a.seed()
        first.syncNow(url, "", path, includeMedia = false).getOrThrow()
        first.syncNow(url, "", path, includeMedia = true).getOrThrow()
        assertTrue(second.syncNow(url, "", path, includeMedia = false).exceptionOrNull() is WebDavConfigurationException)
        assertTrue(b.dao.getAllRaw().isEmpty())
        second.syncNow(url, "", path, includeMedia = true).getOrThrow(); assertRestored()
        b.dao.softDelete("alias", 20)
        second.syncNow(url, "", path, includeMedia = true).getOrThrow()
        first.syncNow(url, "", path, includeMedia = true).getOrThrow()
        assertTrue(a.dao.getAllRaw().first { it.id == "alias" }.isDeleted)
        assertNotNull(a.resolver.privateCopy(a.dao.getAllRaw().first { it.id == "photo" }))
    }
}
