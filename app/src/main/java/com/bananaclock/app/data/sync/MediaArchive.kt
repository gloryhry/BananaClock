package com.bananaclock.app.data.sync

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Both the archive and staging directory are private scratch space owned by the caller. */
internal object MediaArchive {
    private const val MANIFEST = "manifest.json"
    private val objectName = Regex("media/[0-9a-f]{64}")

    suspend fun write(target: File, snapshot: PortableSnapshot, files: Map<String, File>) {
        currentCoroutineContext().ensureActive()
        val manifest = PortableCodec.encode(snapshot)
        val objects = snapshot.objects()
        require(files.keys == objects.keys) { "备份缺少媒体或包含多余文件" }
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            zip.putNextEntry(entry(MANIFEST))
            for (offset in manifest.indices step 65536) {
                currentCoroutineContext().ensureActive()
                zip.write(manifest, offset, minOf(65536, manifest.size - offset))
            }
            zip.closeEntry()
            zip.setLevel(Deflater.BEST_SPEED)
            for ((hash, size) in objects) {
                currentCoroutineContext().ensureActive()
                zip.putNextEntry(entry("media/$hash"))
                val actual = files.getValue(hash).inputStream().use { digestMedia(it, zip, size) }
                require(actual == (hash to size)) { "媒体文件已发生变化，请重新备份" }
                zip.closeEntry()
            }
        }
        // Verify what actually reached disk, without extracting a second copy of the library.
        RandomAccessFile(target, "r").use { file ->
            val index = file.directory()
            file.consume(index.getValue(MANIFEST)) { input ->
                require(digestMedia(input, limit = manifest.size.toLong()) == digestMedia(manifest.inputStream())) {
                    "备份清单写入失败"
                }
            }
            file.verifyObjects(index, objects, staging = null)
        }
    }

    suspend fun read(source: File, staging: File): Pair<PortableSnapshot, Map<String, File>> {
        currentCoroutineContext().ensureActive()
        return RandomAccessFile(source, "r").use { file ->
            val index = file.directory()
            val manifest = index.getValue(MANIFEST)
            val bytes = file.consume(manifest) { input ->
                ByteArray(manifest.size.toInt()).also { DataInputStream(input).readFully(it) }
            }
            val snapshot = PortableCodec.decode(bytes)
            check(staging.isDirectory || staging.mkdirs()) { "无法创建备份暂存目录" }
            snapshot to file.verifyObjects(index, snapshot.objects(), staging)
        }
    }

    // A fixed DOS-range timestamp avoids extended timestamp records, including on mis-set clocks.
    private fun entry(name: String) = ZipEntry(name).apply { time = 946684800000L }

    private fun PortableSnapshot.objects() = media.filterNot { it.isDeleted }
        .associate { requireNotNull(it.sha256) to requireNotNull(it.sizeBytes) }

    private suspend fun RandomAccessFile.verifyObjects(
        index: Map<String, Header>, objects: Map<String, Long>, staging: File?,
    ): Map<String, File> {
        require(index.size == objects.size + 1 && objects.all { (hash, size) ->
            index["media/$hash"]?.size == size
        }) { "备份媒体与清单不一致" }
        val extracted = mutableMapOf<String, File>()
        var remaining = MAX_TOTAL_BYTES
        for ((hash, size) in objects) {
            currentCoroutineContext().ensureActive()
            // Never use an archive name, display name or logical ID as a filesystem path.
            val temp = staging?.let { File.createTempFile("asset_", ".bin", it) }
            val actual = consume(index.getValue("media/$hash")) { input ->
                temp?.outputStream().use { digestMedia(input, it, minOf(size, remaining)) }
            }
            require(actual == (hash to size)) { "备份媒体长度或哈希校验失败" }
            remaining -= actual.second
            if (temp != null) extracted[hash] = temp
        }
        currentCoroutineContext().ensureActive()
        return extracted
    }

    // ZipInputStream checks local CRCs and sizes at EOF, but doesn't inspect the central directory
    // or expose Unix file types. Accept only a single-disk ZIP32 with no comments or extra fields.
    private const val END_SIZE = 22
    private const val CENTRAL_SIZE = 46
    private const val LOCAL_SIZE = 30
    private const val DESCRIPTOR = 0x0008
    private const val UTF8 = 0x0800
    private const val INVALID = "备份 ZIP 已损坏或格式不受支持"

    private data class Header(
        val name: String, val flags: Int, val method: Int, val crc: Long,
        val compressed: Long, val size: Long, val offset: Long,
    ) {
        val hasDescriptor = flags and DESCRIPTOR != 0
        val end = offset + LOCAL_SIZE + name.length + compressed + if (hasDescriptor) 16 else 0
    }

    private fun RandomAccessFile.record(length: Int): ByteBuffer =
        ByteBuffer.wrap(ByteArray(length).also { readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)

    private fun ByteBuffer.u16(offset: Int) = getShort(offset).toInt() and 0xffff
    private fun ByteBuffer.u32(offset: Int) = getInt(offset).toLong() and 0xffffffffL

    private suspend fun RandomAccessFile.directory(): Map<String, Header> {
        val length = length()
        require(length in END_SIZE.toLong()..MAX_ARCHIVE_BYTES) { "备份 ZIP 过大或不完整" }
        seek(length - END_SIZE)
        val end = record(END_SIZE)
        val count = end.u16(10)
        val start = end.u32(16)
        require(end.getInt(0) == 0x06054b50 && end.getInt(4) == 0 && end.u16(20) == 0 &&
            count in 1..MAX_MEDIA_ENTRIES + 1 && end.u16(8) == count &&
            start + end.u32(12) == length - END_SIZE) { INVALID }

        seek(start)
        val index = mutableMapOf<String, Header>()
        repeat(count) {
            currentCoroutineContext().ensureActive()
            val central = record(CENTRAL_SIZE)
            val nameLength = central.u16(28)
            val flags = central.u16(8)
            val method = central.u16(10)
            val type = central.u16(40) and 0xf000
            // Reject links and special files even if the claimed creator OS is not Unix.
            require(central.getInt(0) == 0x02014b50 && central.u16(6) <= 20 &&
                (type == 0 || type == 0x8000) && central.u16(38) and 0x458 == 0 &&
                flags and (UTF8 or DESCRIPTOR).inv() == 0 &&
                (method == ZipEntry.DEFLATED || (method == ZipEntry.STORED && flags and DESCRIPTOR == 0)) &&
                (nameLength == MANIFEST.length || nameLength == 70) &&
                central.getInt(30) == 0 && central.u16(34) == 0) { INVALID }
            val name = String(record(nameLength).array(), Charsets.US_ASCII)
            require(name == MANIFEST || name.matches(objectName)) { "备份包含非法条目" }
            val header = Header(name, flags, method, central.u32(16), central.u32(20), central.u32(24), central.u32(42))
            val limit = if (name == MANIFEST) MAX_MANIFEST_BYTES.toLong() else MAX_MEDIA_BYTES
            require(header.size in 1..limit && header.compressed > 0 && header.end <= start &&
                (method != ZipEntry.STORED || header.compressed == header.size)) { INVALID }
            require(index.put(name, header) == null) { "备份包含重复条目" }
        }
        require(filePointer == length - END_SIZE && MANIFEST in index) { INVALID }
        // Account for every byte: no prefixed data, overlapping entries or hidden local records.
        var next = 0L
        for (header in index.values.sortedBy { it.offset }) {
            require(header.offset == next) { INVALID }
            next = header.end
        }
        require(next == start) { INVALID }
        return index
    }

    private suspend fun <T> RandomAccessFile.consume(header: Header, readBody: suspend (InputStream) -> T): T {
        val context = currentCoroutineContext()
        context.ensureActive()
        seek(header.offset)
        val local = record(LOCAL_SIZE)
        require(local.getInt(0) == 0x04034b50 && local.u16(4) <= 20 && local.u16(6) == header.flags &&
            local.u16(8) == header.method && local.u16(26) == header.name.length && local.u16(28) == 0) { INVALID }
        if (header.hasDescriptor) {
            require(local.u32(14) == 0L && local.u32(18) == 0L && local.u32(22) == 0L) { INVALID }
            seek(header.end - 16)
            require(record(4).getInt(0) == 0x08074b50) { INVALID }
        }
        seek(header.offset)
        val file = this
        val region = object : InputStream() {
            override fun read(): Int = if (file.filePointer < header.end) file.read() else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                context.ensureActive()
                if (len == 0) return 0
                val left = header.end - file.filePointer
                return if (left <= 0) -1 else file.read(b, off, minOf(len.toLong(), left).toInt())
            }
        }
        return ZipInputStream(region.buffered(65536)).use { zip ->
            val entry = requireNotNull(zip.nextEntry) { INVALID }
            require(entry.name == header.name) { INVALID }
            val result = readBody(zip)
            require(zip.read() == -1 && entry.crc == header.crc && entry.size == header.size &&
                entry.compressedSize == header.compressed) { INVALID }
            result
        }
    }
}
