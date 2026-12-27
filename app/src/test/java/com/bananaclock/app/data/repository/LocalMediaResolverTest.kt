package com.bananaclock.app.data.repository

import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalMediaResolverTest {
    @get:Rule val storage = TemporaryFolder()

    private fun asset(file: File, type: String = "IMAGE") = CustomMediaAssetEntity(
        type = type, displayName = file.name, localFilePath = file.absolutePath,
    )

    @Test fun acceptsOnlyExistingPrivateCopiesOfTheRightType() {
        val image = storage.newFolder("media", "images").resolve("cover.jpg").apply { createNewFile() }
        val audio = storage.newFolder("media", "audio").resolve("track.mp3").apply { createNewFile() }
        assertEquals(image.canonicalFile, resolveMediaFile(storage.root, asset(image)))
        assertEquals(audio.canonicalFile, resolveMediaFile(storage.root, asset(audio, "AUDIO")))
        assertNull(resolveMediaFile(storage.root, asset(image, "AUDIO")))
        assertNull(resolveMediaFile(storage.root, asset(audio)))
        assertNull(resolveMediaFile(storage.root, asset(image, "UNKNOWN")))
        assertNull(resolveMediaFile(storage.root, asset(image).copy(isDeleted = true)))
        assertNull(resolveMediaFile(storage.root, asset(storage.newFolder("media", "images", "nested"))))
        image.delete()
        assertNull(resolveMediaFile(storage.root, asset(image)))
    }

    @Test fun doesNotRebindForeignPathsOrAcceptTraversal() {
        val images = storage.newFolder("media", "images")
        images.resolve("cover.jpg").createNewFile()
        val other = storage.newFolder("other").resolve("cover.jpg").apply { createNewFile() }
        assertNull(resolveMediaFile(storage.root, asset(other)))
        assertNull(resolveMediaFile(storage.root, asset(images.resolve("../images/cover.jpg"))))
        assertNull(resolveMediaFile(storage.root, asset(images.resolve("../../other/cover.jpg"))))
    }

    @Test fun rejectsLinkedFilesAndDirectoriesButAllowsAnAliasForFilesDir() {
        val files = storage.newFolder("files")
        val alias = storage.root.resolve("alias")
        Files.createSymbolicLink(alias.toPath(), files.toPath())
        val images = storage.newFolder("files", "media", "images")
        val cover = images.resolve("cover.jpg").apply { createNewFile() }
        assertEquals(cover.canonicalFile, resolveMediaFile(alias, asset(alias.resolve("media/images/cover.jpg"))))
        assertEquals(cover.canonicalFile, resolveMediaFile(alias, asset(cover)))

        val link = images.resolve("linked.jpg")
        Files.createSymbolicLink(link.toPath(), cover.toPath())
        assertNull(resolveMediaFile(files, asset(link)))
        val audio = files.resolve("media/audio")
        Files.createSymbolicLink(audio.toPath(), images.toPath())
        assertNull(resolveMediaFile(files, asset(audio.resolve("cover.jpg"), "AUDIO")))
    }
}
