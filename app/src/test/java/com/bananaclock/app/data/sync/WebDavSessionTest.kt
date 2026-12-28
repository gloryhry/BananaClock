package com.bananaclock.app.data.sync

import com.bananaclock.app.data.local.entity.TodoItemEntity
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercise the real HTTP requests with a deterministic in-memory DAV server, never a live URL. */
class WebDavSessionTest {
    @get:Rule val temporary = TemporaryFolder()
    private val target = WebDavProtocol.buildTarget(WebDavProtocol.parseHttpsUrl("https://dav.test/"), "clock")
    private val original = ByteArray(150_000) { it.toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(original).toHexString()
    private val image = PortableMediaAsset("a", "IMAGE", "photo.jpg", 1, 1, sha256 = hash, sizeBytes = original.size.toLong())
    private val photo = PortableSnapshot(media = listOf(image))
    private val cache = WebDavObjectCache()
    private val requests = mutableListOf<Request>()
    private val writes get() = requests.filter { it.method == "PUT" }
    private val snapshotWrites get() = writes.filter { it.url == target.snapshot }
    private val objectReads get() = requests.filter { it.method == "GET" && it.url != target.snapshot }
    private var manifest: ByteArray? = null
    private var etag: String? = "\"v1\""
    private var stored: ByteArray? = null
    private var intercept: (Request) -> Response? = { null }

    private fun Request.reply(code: Int, bytes: ByteArray? = null, tag: String? = null): Response =
        Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code).message("test")
            .apply { if (tag != null) header("ETag", tag) }
            .body((bytes ?: byteArrayOf()).toResponseBody()).build()

    private fun Request.payload(): ByteArray = Buffer().also { body!!.writeTo(it) }.readByteArray()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request()
        requests += req
        assertEquals("Basic test", req.header("Authorization"))
        intercept(req) ?: when {
            req.method == "MKCOL" -> req.reply(405)
            req.url == target.snapshot && req.method == "GET" ->
                if (manifest == null) req.reply(404) else req.reply(200, manifest, etag)
            req.url == target.snapshot && req.method == "PUT" -> {
                if (manifest == null) assertEquals("*", req.header("If-None-Match"))
                else assertEquals(etag, req.header("If-Match"))
                manifest = req.payload()
                etag = "\"v${requests.size}\""
                req.reply(204)
            }
            req.url.pathSegments.last() != hash -> error("Unexpected URL ${req.url}")
            req.method == "GET" -> when {
                stored == null -> req.reply(404)
                req.header("If-None-Match") == "\"obj\"" -> req.reply(304, tag = "\"obj\"")
                else -> req.reply(200, stored, "\"obj\"")
            }
            req.method == "PUT" -> {
                assertEquals("*", req.header("If-None-Match"))
                assertNull(stored)
                stored = req.payload()
                req.reply(201)
            }
            else -> error("Unexpected request $req")
        }
    }.build()

    private inner class Local(var snapshot: PortableSnapshot = photo, var bytes: ByteArray? = original) : WebDavLocal {
        var prepares = 0
        var applies = 0
        var verifies = 0
        var onApply: () -> Unit = {}
        var mergeConcurrent: (SyncSnapshot) -> SyncSnapshot = { it }
        var onVerify: () -> Unit = {}
        var stages = 0

        override suspend fun <T> withStaging(block: suspend (File) -> T): T {
            stages++
            val dir = temporary.newFolder()
            return try { block(dir) } finally { dir.deleteRecursively() }
        }

        override suspend fun prepare(remote: PortableSnapshot?, staging: File?): WebDavCandidate {
            prepares++
            val candidate = PortableSnapshot(
                data = SyncMerger.merge(snapshot.data, remote?.data ?: SyncSnapshot()),
                media = if (staging == null) emptyList() else mergeMedia(snapshot.media, remote?.media.orEmpty()),
            )
            val available = if (staging == null || bytes == null) emptyMap() else
                mapOf(hash to File(staging, "local").apply { writeBytes(bytes!!) })
            return WebDavCandidate(candidate, available, verify = { files ->
                verifies++
                onVerify()
                if (candidate.media.any { !it.isDeleted }) assertArrayEquals(original, files.getValue(hash).readBytes())
            }) { files ->
                applies++
                onApply()
                if (staging != null) bytes = files[hash]?.readBytes()
                snapshot = candidate.copy(data = mergeConcurrent(candidate.data))
                SnapshotApplyResult(snapshot.data)
            }
        }
    }

    private fun sync(local: Local, includeMedia: Boolean = true, username: String = "alice"): String = runBlocking {
        cache.selectTarget(target, username)
        WebDavSession(WebDavTransport(http, "Basic test"), target, cache) {}.sync(local, includeMedia)
    }

    @Test fun uploadsObjectsOnceBeforeSnapshotAndOnlyReusesVerifiedTagsForSameTarget() {
        val local = Local(photo.copy(media = listOf(image.copy(id = "b"), image)))
        sync(local)
        assertArrayEquals(original, stored)
        assertEquals(listOf(hash, "sync_snapshot.json"), writes.map { it.url.pathSegments.last() })
        assertEquals(2, PortableCodec.decode(manifest!!).media.size)
        sync(local) // First reuse hashes the actual bytes.
        assertNull(objectReads.last().header("If-None-Match"))
        sync(local)
        assertEquals("\"obj\"", objectReads.last().header("If-None-Match"))
        sync(local, username = "bob")
        assertNull(objectReads.last().header("If-None-Match"))
        assertEquals(2, writes.size)
        assertEquals(4, local.verifies)
    }

    @Test fun freshDeviceAndMissingLocalCopyDownloadEvenWhenSnapshotUnchanged() {
        manifest = PortableCodec.encode(photo)
        stored = original
        val local = Local(PortableSnapshot(), null)
        sync(local)
        assertArrayEquals(original, local.bytes)
        local.bytes = null
        sync(local)
        assertNull(objectReads.last().header("If-None-Match"))
        assertArrayEquals(original, local.bytes)
        assertTrue(writes.isEmpty())
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    @Test fun missingRemoteObjectIsRepairedEvenWithoutSnapshotChanges() {
        manifest = PortableCodec.encode(photo)
        sync(Local())
        assertArrayEquals(original, stored)
        assertEquals(1, writes.size)
        assertTrue(snapshotWrites.isEmpty())
    }

    @Test fun weak304CannotBypassReverification() {
        manifest = PortableCodec.encode(photo)
        stored = original
        val local = Local()
        sync(local)
        stored = original.copyOf().apply { this[5]++ }
        intercept = { req ->
            if (req.header("If-None-Match") != null) req.reply(304, tag = "W/\"obj\"") else null
        }
        assertThrows(WebDavConfigurationException::class.java) { sync(local) }
        assertEquals(3, objectReads.size)
        assertNull(objectReads.last().header("If-None-Match"))
        assertEquals(1, local.applies)
        assertTrue(writes.isEmpty())
    }

    @Test fun deletionWinsWithoutObjectTransferOrRemoteDelete() {
        manifest = PortableCodec.encode(photo)
        val tombstone = image.copy(isDeleted = true, sha256 = null, sizeBytes = null)
        sync(Local(photo.copy(media = listOf(tombstone)), null))
        assertEquals(tombstone, PortableCodec.decode(manifest!!).media.single())
        assertTrue(objectReads.isEmpty())
        assertFalse(requests.any { it.method == "DELETE" })
    }

    @Test fun legacyPathsAreDiscardedAndNoMediaIsSentWithoutConsent() {
        manifest = """{"schemaVersion":1,"mediaAssets":[{"localFilePath":"/secret"}]}""".encodeToByteArray()
        val local = Local()
        assertTrue(sync(local, includeMedia = false).contains("1 条"))
        assertEquals(0, local.stages)
        assertFalse(manifest!!.decodeToString().contains("secret"))
        assertEquals(1, WebDavProtocol.decode(manifest!!, etag, false).version)
        assertTrue(requests.none { it.url.pathSegments.contains("media") })
        sync(Local()) // Explicit upgrade of the same authoritative file.
        assertEquals(photo.media, PortableCodec.decode(manifest!!).media)
        requests.clear()
        assertThrows(WebDavConfigurationException::class.java) { sync(local, includeMedia = false) }
        assertTrue(writes.isEmpty())
        assertTrue(requests.none { it.url.pathSegments.contains("media") })
        assertEquals(1, local.prepares)
    }

    @Test fun object412RequiresActualMatchingBytesBeforePublishing() {
        intercept = { req ->
            if (req.method == "PUT" && req.url != target.snapshot) {
                assertEquals("*", req.header("If-None-Match"))
                stored = original.copyOf().apply { this[0]++ }
                req.reply(412)
            } else null
        }
        val local = Local()
        assertThrows(WebDavConfigurationException::class.java) { sync(local) }
        assertEquals(2, objectReads.size)
        assertNull(manifest)
        assertEquals(0, local.applies)
        stored = null
        intercept = { req ->
            if (req.method == "PUT" && req.url != target.snapshot) {
                stored = original
                req.reply(412)
            } else null
        }
        sync(local)
        assertEquals(4, objectReads.size)
        assertEquals(1, snapshotWrites.size)
    }

    @Test fun existingCorruptOrMissingRequiredObjectStopsWithoutOverwriteOrLocalCommit() {
        manifest = PortableCodec.encode(photo)
        val local = Local(PortableSnapshot(), null)
        for (bad in listOf(null, byteArrayOf(1), original.copyOf().apply { this[1]++ })) {
            stored = bad
            assertThrows(WebDavConfigurationException::class.java) { sync(local) }
        }
        assertTrue(writes.isEmpty())
        assertEquals(0, local.applies)
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    @Test fun incompleteOrInvalidTransferNeverPublishesSnapshot() {
        val local = Local()
        intercept = { req -> if (req.method == "PUT") throw IOException("interrupted") else null }
        val failure = assertThrows(IOException::class.java) { sync(local) }
        assertFalse(failure is WebDavConfigurationException)
        intercept = { null }
        local.onVerify = { throw IllegalArgumentException("bad audio") }
        assertThrows(WebDavConfigurationException::class.java) { sync(local) }
        local.onVerify = { throw CancellationException() }
        assertThrows(CancellationException::class.java) { sync(local) }
        assertTrue(snapshotWrites.isEmpty())
        assertEquals(0, local.applies)
    }

    @Test fun conflictRereadsAndMergesWinnerInsteadOfReplayingOldBody() {
        for (code in listOf(409, 412)) {
            requests.clear()
            manifest = null
            val winner = TodoItemEntity(id = "new", title = "other device")
            intercept = { req ->
                if (req.url == target.snapshot && req.method == "PUT" && snapshotWrites.size == 1) {
                    manifest = PortableCodec.encode(PortableSnapshot(data = SyncSnapshot(todos = listOf(winner))))
                    etag = "\"winner\""
                    req.reply(code)
                } else null
            }
            val local = Local()
            sync(local)
            assertEquals(2, local.prepares)
            assertEquals(1, local.applies)
            assertEquals(winner, PortableCodec.decode(manifest!!).data.todos.single())
            assertEquals("\"winner\"", snapshotWrites.last().header("If-Match"))
        }
    }

    @Test fun unchanged409IsPermanentAndRepeated412StopsAfterThreeAttempts() {
        val local = Local()
        for (code in listOf(409, 412)) {
            requests.clear()
            intercept = { req -> if (req.url == target.snapshot && req.method == "PUT") req.reply(code) else null }
            if (code == 409) assertThrows(WebDavConfigurationException::class.java) { sync(local) }
            else assertThrows(WebDavConflictException::class.java) { sync(local) }
            assertEquals(if (code == 409) 1 else 3, snapshotWrites.size)
        }
        assertEquals(0, local.applies)
    }

    @Test fun weakOrMissingValidatorRedirectAndUnknownVersionCannotBecomeEmptySnapshots() {
        val local = Local()
        manifest = PortableCodec.encode(PortableSnapshot())
        for (invalid in listOf("W/\"weak\"", null)) {
            etag = invalid
            assertThrows(WebDavConfigurationException::class.java) { sync(local) }
        }
        etag = "\"valid\""
        for (body in listOf("{}", "{\"schemaVersion\":3}", "{\"schemaVersion\":2}", "")) {
            manifest = body.encodeToByteArray()
            assertThrows(WebDavConfigurationException::class.java) { sync(local) }
        }
        intercept = { req -> req.reply(302).newBuilder().header("Location", "https://other.test/").build() }
        assertThrows(WebDavConfigurationException::class.java) { sync(local) }
        assertTrue(requests.all { it.url.host == "dav.test" })
        assertTrue(writes.isEmpty())
        assertEquals(0, local.prepares)
    }

    @Test fun publishedSnapshotAndLostLocalCommitAreIdempotentlyRecovered() {
        val local = Local()
        local.onApply = { throw IOException("disk failure") }
        assertThrows(IOException::class.java) { sync(local) }
        assertEquals(photo.media, PortableCodec.decode(manifest!!).media)
        local.onApply = {}
        sync(local)
        assertEquals(1, snapshotWrites.size)
        assertEquals(2, local.applies)
        assertTrue(temporary.root.listFiles()!!.isEmpty())
    }

    @Test fun concurrentBusinessEditIsPublishedByFreshRound() {
        val local = Local()
        val edit = TodoItemEntity(id = "during", title = "added during upload")
        local.mergeConcurrent = { it.copy(todos = listOf(edit)) }
        sync(local)
        assertEquals(2, local.prepares)
        assertEquals(2, snapshotWrites.size)
        assertEquals(edit, PortableCodec.decode(manifest!!).data.todos.single())
    }

    @Test fun localMediaChangesForceReprepareAndPersistentChangesSignalRetry() {
        val local = Local()
        local.onVerify = { if (local.verifies == 1) throw MediaChangedException() }
        sync(local)
        assertEquals(2, local.prepares)
        assertEquals(1, local.applies)
        local.onApply = { throw MediaChangedException() }
        assertThrows(WebDavConflictException::class.java) { sync(local) }
        assertEquals(5, local.prepares)
        assertEquals(1, snapshotWrites.size)
    }
}
