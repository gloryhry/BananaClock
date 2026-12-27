package com.bananaclock.app.data.repository

import android.content.Context
import androidx.annotation.WorkerThread
import com.bananaclock.app.data.local.dao.CustomMediaDao
import com.bananaclock.app.data.local.entity.CustomMediaAssetEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Only resolved, device-local copies may enter media pickers or playback. */
data class LocalMedia(val id: String, val displayName: String, val file: File)

class LocalMediaResolver @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val dao: CustomMediaDao,
) {
    fun observeAvailable(type: String): Flow<List<LocalMedia>> = dao.observeAll().map { rows ->
        rows.mapNotNull { asset ->
            if (asset.type != type) return@mapNotNull null
            privateCopy(asset)?.let { LocalMedia(asset.id, asset.displayName, it) }
        }
    }.flowOn(Dispatchers.IO)

    fun observeFile(type: String, id: String): Flow<File?> = dao.observeAll().map { rows ->
        rows.firstOrNull { it.id == id && it.type == type }?.let(::privateCopy)
    }.flowOn(Dispatchers.IO)

    @WorkerThread
    fun privateCopy(asset: CustomMediaAssetEntity): File? = resolveMediaFile(context.filesDir, asset)

    @WorkerThread
    fun directory(type: String): File = mediaDirectory(context.filesDir, type)
}

private fun mediaDirectory(filesDir: File, type: String): File {
    val folder = when (type) {
        "IMAGE" -> "media/images"
        "AUDIO" -> "media/audio"
        else -> error("不支持的媒体类型")
    }
    val directory = File(filesDir, folder)
    check(directory.canonicalFile == File(filesDir.canonicalFile, folder)) { "媒体目录无效" }
    return directory
}

@WorkerThread
internal fun resolveMediaFile(filesDir: File, asset: CustomMediaAssetEntity): File? {
    if (asset.isDeleted) return null
    return runCatching {
        val directory = mediaDirectory(filesDir, asset.type)
        val recorded = File(asset.localFilePath)
        val canonicalDir = directory.canonicalFile
        // Android may alias filesDir. Reject other parents even when a same-named file exists here.
        File(canonicalDir, recorded.name).takeIf { expected ->
            (recorded.parentFile == directory || recorded.parentFile == canonicalDir) &&
                recorded.canonicalFile == expected && expected.isFile && expected.canRead()
        }
    }.getOrNull()
}
