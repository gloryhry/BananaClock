package com.bananaclock.app.data.sync

import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import com.bananaclock.app.data.local.entity.TodoItemEntity
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PortableSnapshotTest {
    private val image = PortableMediaAsset("image", "IMAGE", "封面.png", 1, 2, sha256 = "a".repeat(64), sizeBytes = 3)
    private val removed = image.copy(isDeleted = true, sha256 = null, sizeBytes = null)
    private val todo = TodoItemEntity(title = "阅读", customBackgroundUri = "custom:image")
    private val snapshot = PortableSnapshot(data = SyncSnapshot(todos = listOf(todo)), media = listOf(image))

    @Test fun roundTripKeepsLogicalReferencesAndCannotSerializeLocalRows() {
        val encoded = PortableCodec.encode(snapshot)
        assertEquals(snapshot, PortableCodec.decode(encoded))
        assertFalse(encoded.decodeToString().contains("localFilePath"))
        assertFalse(encoded.decodeToString().contains("mediaAssets"))
        val legacy = CustomMediaAssetEntity(type = "IMAGE", displayName = "封面", localFilePath = "/other/device")
        invalid(snapshot.copy(data = snapshot.data.copy(mediaAssets = listOf(legacy))))
        invalid(snapshot.copy(data = SyncSnapshot(todos = listOf(todo.copy(customBackgroundUri = "content://private/foo")))))
        val json = encoded.decodeToString()
        for (bad in listOf(json.replace("\"media\":", "\"localFilePath\":\"/private/foo\",\"media\":"),
            json.replace("\"schemaVersion\":2", "\"schemaVersion\":3"), "{}", json.dropLast(1))) {
            assertThrows(IllegalArgumentException::class.java) { PortableCodec.decode(bad.encodeToByteArray()) }
        }
    }

    @Test fun missingOrDeletedLegacyCoversAreReportedWithoutBreakingLiveReferences() {
        assertNull(snapshot.data.missingCoverWarning(listOf(image)))
        assertNotNull(snapshot.data.missingCoverWarning(emptyList()))
        assertNotNull(snapshot.data.missingCoverWarning(listOf(removed)))
        assertNull(SyncSnapshot(todos = listOf(todo.copy(isDeleted = true))).missingCoverWarning(emptyList()))
    }

    @Test fun rejectBadMetadataAndDuplicateIds() {
        for (bad in listOf(image.copy(id = "../x"), image.copy(type = "VIDEO"), image.copy(sizeBytes = 0),
            image.copy(displayName = "/data/data/image"), image.copy(sha256 = "x".repeat(64)),
            image.copy(sha256 = null), image.copy(isDeleted = true))) invalid(snapshot.copy(media = listOf(bad)))
        invalid(snapshot.copy(media = listOf(image, image)))
        invalid(snapshot.copy(media = listOf(image, image.copy(id = "also", sizeBytes = 8))))
        invalid(snapshot.copy(media = listOf(image, image.copy(id = "audio", type = "AUDIO"))))
        invalid(snapshot.copy(data = SyncSnapshot(todos = listOf(todo, todo))))
        PortableCodec.validate(snapshot.copy(media = listOf(removed)))
    }

    @Test fun exactLimitsCountContentOnlyOnce() {
        val largest = image.copy(sizeBytes = MAX_MEDIA_BYTES)
        PortableCodec.validate(snapshot.copy(media = listOf(largest)))
        invalid(snapshot.copy(media = listOf(largest.copy(sizeBytes = MAX_MEDIA_BYTES + 1))))
        val ten = (1..10).map { largest.copy(id = "image-$it", sha256 = it.toString(16).padStart(64, '0')) }
        val last = image.copy(sizeBytes = MAX_TOTAL_BYTES - 10 * MAX_MEDIA_BYTES)
        PortableCodec.validate(snapshot.copy(media = ten + last + last.copy(id = "duplicate")))
        invalid(snapshot.copy(media = ten + last.copy(sizeBytes = last.sizeBytes!! + 1)))
    }

    @Test fun sameTimestampConvergesAndTombstonesCannotBeRevivedByOlderRecords() {
        val other = image.copy(sha256 = "b".repeat(64))
        for (winner in listOf(other, removed, image.copy(updatedAt = 5), image.copy(displayName = "更晚.png"))) {
            val first = mergeMedia(listOf(image), listOf(winner))
            assertEquals(listOf(winner), first)
            assertEquals(first, mergeMedia(listOf(winner), listOf(image)))
            assertEquals(first, mergeMedia(first, first))
        }
        assertEquals(listOf(removed), mergeMedia(listOf(removed), listOf(image.copy(updatedAt = 1))))
        assertEquals(2, mergeMedia(listOf(image), listOf(image.copy(id = "another"))).size)
    }

    @Test fun streamedCopiesVerifyContentAndStopBeforeWritingExcess() {
        val out = ByteArrayOutputStream()
        val result = runBlocking { digestMedia("abc".byteInputStream(), out, 3) }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad" to 3L, result)
        assertEquals("abc", out.toString())
        assertThrows(IllegalArgumentException::class.java) { runBlocking { digestMedia("ab".byteInputStream(), out, 1) } }
        assertEquals("abc", out.toString())
    }

    private fun invalid(value: PortableSnapshot) {
        assertThrows(IllegalArgumentException::class.java) { PortableCodec.encode(value) }
    }
}
