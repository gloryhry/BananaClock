package com.bananaclock.app.data.sync

import com.bananaclock.app.data.local.entity.TodoCollectionEntity
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MediaArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val archive get() = File(temp.root, "backup.zip")
    private val manifest = "manifest.json"
    private val empty = PortableCodec.encode(PortableSnapshot())

    @Test fun roundTripDeduplicatesAndPreservesLogicalReferencesAndBytes() = runBlocking {
        val image = ByteArray(180_000) { (it * 17).toByte() }
        val audio = byteArrayOf(1, -1, 0, 42)
        val cover = asset(image)
        val sound = asset(audio).copy(id = "sound", type = "AUDIO", durationMillis = 15L)
        val snapshot = PortableSnapshot(
            data = SyncSnapshot(collections = listOf(TodoCollectionEntity(name = "阅读", backgroundPosterKey = "custom:cover"))),
            media = listOf(cover, cover.copy(id = "shared"), sound,
                cover.copy(id = "deleted", isDeleted = true, sha256 = null, sizeBytes = null)),
        )
        val files = mapOf(
            cover.sha256!! to temp.newFile().apply { writeBytes(image) },
            sound.sha256!! to temp.newFile().apply { writeBytes(audio) },
        )
        MediaArchive.write(archive, snapshot, files)
        ZipFile(archive).use { zip ->
            assertEquals(listOf(manifest, "media/${cover.sha256}", "media/${sound.sha256}"), zip.entries().toList().map { it.name })
        }
        val staging = temp.newFolder()
        val (restored, staged) = MediaArchive.read(archive, staging)
        assertEquals(snapshot, restored)
        assertEquals(files.keys, staged.keys)
        for ((hash, file) in staged) {
            assertEquals(staging, file.parentFile)
            assertTrue(file.name.startsWith("asset_"))
            assertArrayEquals(files.getValue(hash).readBytes(), file.readBytes())
        }
    }

    @Test fun acceptsStoredEntriesAndDoesNotDependOnManifestOrder() = runBlocking {
        val bytes = byteArrayOf(42, 19)
        val asset = asset(bytes)
        val snapshot = PortableSnapshot(media = listOf(asset))
        pack("media/${asset.sha256}" to bytes, manifest to PortableCodec.encode(snapshot), stored = true)
        val (restored, files) = MediaArchive.read(archive, temp.newFolder())
        assertEquals(snapshot, restored)
        assertArrayEquals(bytes, files.values.single().readBytes())
    }

    @Test fun exportRequiresOriginalFilesAndChecksChangedBytes() = runBlocking {
        val asset = asset(byteArrayOf(1, 2))
        val snapshot = PortableSnapshot(media = listOf(asset))
        reject { MediaArchive.write(archive, snapshot, emptyMap()) }
        for (changed in listOf(byteArrayOf(1), byteArrayOf(2, 1), byteArrayOf(1, 2, 3))) {
            val file = temp.newFile().apply { writeBytes(changed) }
            reject { MediaArchive.write(archive, snapshot, mapOf(asset.sha256!! to file)) }
        }
    }

    @Test fun rejectsMissingExtraAndHashMismatchEvenWhenZipCrcIsValid() = runBlocking {
        val bytes = byteArrayOf(3, 4, 5)
        val asset = asset(bytes)
        val index = PortableCodec.encode(PortableSnapshot(media = listOf(asset)))
        val name = "media/${asset.sha256}"
        rejectsArchive(pack(manifest to index))
        rejectsArchive(pack(manifest to empty, name to bytes))
        rejectsArchive(pack(manifest to index, name to bytes.reversedArray()))
        rejectsArchive(pack(manifest to index, name to bytes.copyOf(2)))
    }

    @Test fun rejectsUnsafePathsDuplicateNamesAndNonRegularFiles() = runBlocking {
        val outside = File(temp.root, "escape")
        for (name in listOf("../escape", "/escape", "media/../escape", "media\\escape", "media/", "extra.json")) {
            rejectsArchive(pack(manifest to empty, name to byteArrayOf(1)))
            assertFalse(outside.exists())
        }
        // ZipOutputStream disallows duplicates; rename the second entry in both headers.
        val duplicate = pack(manifest to empty, "manifest.jsoN" to empty)
        rejectsArchive(duplicate.patch { central ->
            val second = central + 46 + manifest.length
            val local = getInt(second + 42)
            put(second + 46 + manifest.lastIndex, 'n'.code.toByte())
            put(local + 30 + manifest.lastIndex, 'n'.code.toByte())
        })
        val valid = pack(manifest to empty)
        rejectsArchive(valid.patch { central -> putInt(central + 38, 0xa1ff0000.toInt()) }) // Unix symlink
        rejectsArchive(valid.patch { central -> putInt(central + 38, 0x0400) }) // DOS reparse point
        rejectsArchive(valid.patch { central -> putInt(central + 38, 0x10) }) // Directory
    }

    @Test fun rejectsTruncationEncryptionAndCentralLocalDisagreement() = runBlocking {
        val valid = pack(manifest to empty)
        rejectsArchive(valid.copyOf(valid.size - 1))
        rejectsArchive(valid + 0)
        rejectsArchive(valid.patch { central -> putShort(central + 8, 1) })
        rejectsArchive(valid.patch { putShort(6, 1) })
        rejectsArchive(valid.patch { put(30, 'x'.code.toByte()) })
        rejectsArchive(valid.patch { central -> putInt(central + 42, 1) })
        rejectsArchive(valid.patch { central -> putInt(central + 16, 0) }) // Central CRC
        rejectsArchive(valid.patch { central -> putInt(central - 12, 0) }) // Data descriptor CRC
        rejectsArchive(valid.patch { central -> putInt(central + 24, empty.size - 1) })
        val stored = pack(manifest to empty, stored = true)
        rejectsArchive(stored.patch { put(30 + manifest.length, ' '.code.toByte()) }) // Actual CRC
    }

    @Test fun rejectsExcessiveContainerEntryAndManifestSizes() = runBlocking {
        val valid = pack(manifest to empty)
        rejectsArchive(valid.patch {
            putShort(limit() - 14, (MAX_MEDIA_ENTRIES + 2).toShort())
            putShort(limit() - 12, (MAX_MEDIA_ENTRIES + 2).toShort())
        })
        rejectsArchive(valid.patch { central -> putInt(central + 24, MAX_MANIFEST_BYTES + 1) })
        RandomAccessFile(archive, "rw").use { it.setLength(MAX_ARCHIVE_BYTES + 1) }
        reject { MediaArchive.read(archive, temp.newFolder()) }
    }

    @Test fun compressedObjectLyingAboutActualLengthCannotFillStaging() = runBlocking {
        val asset = asset(byteArrayOf(0))
        val index = PortableCodec.encode(PortableSnapshot(media = listOf(asset)))
        val large = pack("media/${asset.sha256}" to ByteArray(500_000), manifest to index)
        // Both the directory and the manifest say one byte. Bound the stream before writing it.
        archive.writeBytes(large.patch { central -> putInt(central + 24, 1) })
        val staging = temp.newFolder()
        reject { MediaArchive.read(archive, staging) }
        assertTrue(staging.listFiles()!!.sumOf { it.length() } <= 1L)
    }

    @Test fun cancelledOperationsDoNotCreateFiles() = runBlocking {
        launch { cancel(); MediaArchive.write(archive, PortableSnapshot(), emptyMap()) }.join()
        assertFalse(archive.exists())
        pack(manifest to empty)
        val staging = File(temp.root, "staging")
        launch { cancel(); MediaArchive.read(archive, staging) }.join()
        assertFalse(staging.exists())
    }

    private suspend fun asset(bytes: ByteArray): PortableMediaAsset {
        val (hash, size) = digestMedia(bytes.inputStream())
        return PortableMediaAsset("cover", "IMAGE", "封面.png", 1, 2, sha256 = hash, sizeBytes = size)
    }

    private fun pack(vararg entries: Pair<String, ByteArray>, stored: Boolean = false): ByteArray {
        ZipOutputStream(archive.outputStream()).use { zip ->
            for ((name, bytes) in entries) {
                val entry = ZipEntry(name)
                if (stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return archive.readBytes()
    }

    private fun ByteArray.patch(change: ByteBuffer.(central: Int) -> Unit): ByteArray = copyOf().also {
        val buffer = ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN)
        buffer.change(buffer.getInt(size - 6)) // EOCD offset of the central directory
    }

    private suspend fun rejectsArchive(bytes: ByteArray) {
        archive.writeBytes(bytes)
        reject { MediaArchive.read(archive, temp.newFolder()) }
    }

    private suspend fun reject(block: suspend () -> Unit) {
        val failure = runCatching { block() }.exceptionOrNull()
        assertTrue("Expected a rejected archive, got $failure", failure is IllegalArgumentException || failure is IOException)
    }
}
