package com.bulkcompress.app

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.zip.Zip64Mode
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.apache.commons.compress.archivers.zip.ZipFile
import org.tukaani.xz.LZMA2Options
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipInputStream

enum class Kind { FOLDER, ARCHIVE, FILE }
enum class Format { ZIP, SEVENZ }

/** ZIP signatures used by ordinary ZIP files and ZIP-based .xcl mod packages. */
internal fun isZipContainerSignature(header: ByteArray): Boolean {
    if (header.size < 4 || header[0] != 0x50.toByte() || header[1] != 0x4b.toByte()) return false
    val a = header[2].toInt() and 0xff
    val b = header[3].toInt() and 0xff
    return (a == 0x03 && b == 0x04) || // local file header
        (a == 0x05 && b == 0x06) ||   // empty archive end record
        (a == 0x07 && b == 0x08)      // spanning/data descriptor signature
}

data class Item(
    val id: Long,
    val uri: Uri,
    val name: String,
    val kind: Kind,
    val status: String = "Waiting",
    val inBytes: Long = 0,
    val outBytes: Long = 0,
    val done: Boolean = false
)

data class Result(val inBytes: Long, val outBytes: Long)

interface Sink : Closeable {
    /** size = uncompressed size if known, else -1 */
    fun addEntry(path: String, input: InputStream, size: Long = -1L, onBytes: (Long) -> Unit = {})
}

private const val BUF = 1 shl 16

/** ZIP writer with Zip64, so archives and entries bigger than 4 GB work. */
class ZipSink(out: OutputStream, level: Int, private val check: () -> Unit) : Sink {
    private val zos = ZipArchiveOutputStream(BufferedOutputStream(out, BUF)).apply {
        setLevel(level)
        setUseZip64(Zip64Mode.Always)
    }
    private val seen = HashSet<String>()

    override fun addEntry(path: String, input: InputStream, size: Long, onBytes: (Long) -> Unit) {
        val safePath = safeArchivePath(path)
        require(seen.add(safePath.lowercase(java.util.Locale.ROOT))) { "Duplicate or case-colliding archive entry: $safePath" }
        val e = ZipArchiveEntry(safePath)
        if (size >= 0L) e.size = size
        zos.putArchiveEntry(e)
        val buf = ByteArray(BUF)
        while (true) {
            check()
            val n = input.read(buf)
            if (n < 0) break
            zos.write(buf, 0, n)
            onBytes(n.toLong())
        }
        zos.closeArchiveEntry()
    }

    override fun close() = zos.close()
}

class SevenZSink(file: File, preset: Int, private val check: () -> Unit) : Sink {
    private val sz = SevenZOutputFile(file).also {
        it.setContentMethods(
            listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2, LZMA2Options(preset)))
        )
    }

    override fun addEntry(path: String, input: InputStream, size: Long, onBytes: (Long) -> Unit) {
        val safePath = safeArchivePath(path)
        val buf = ByteArray(BUF)
        var n = input.read(buf)
        val entry = SevenZArchiveEntry()
        entry.setName(safePath)
        entry.setDirectory(false)
        entry.setHasStream(n > 0)
        sz.putArchiveEntry(entry)
        while (n > 0) {
            check()
            sz.write(buf, 0, n)
            onBytes(n.toLong())
            n = input.read(buf)
        }
        sz.closeArchiveEntry()
    }

    override fun close() = sz.close()
}

/** Reject paths that could escape an extraction directory or become ambiguous. */
internal fun safeArchivePath(raw: String): String {
    val normalized = raw.replace('\\', '/')
    require(normalized.isNotBlank()) { "Empty archive entry name" }
    require(!normalized.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
        "Absolute archive entry path is not allowed: $raw"
    }
    val parts = normalized.split('/')
    require(parts.none { it == ".." || it == "." || it.isEmpty() }) {
        "Unsafe archive entry path: $raw"
    }
    return normalized
}

object Compressor {

    fun compress(
        ctx: Context,
        item: Item,
        outDir: DocumentFile,
        format: Format,
        maximum: Boolean,
        cleanJs: Boolean,
        optimizeMedia: Boolean,
        check: () -> Unit,
        progress: (Long) -> Unit = {}
    ): Result {
        val resolver = ctx.contentResolver

        val base = if (item.kind == Kind.FOLDER) item.name
        else item.name.substringBeforeLast('.', item.name)
        // Preserve .xcl only when the input was identified as a ZIP-based XCL package.
        // Choosing 7z intentionally converts the container to .7z.
        val ext = when {
            format == Format.SEVENZ -> "7z"
            item.kind == Kind.ARCHIVE && item.name.endsWith(".xcl", ignoreCase = true) -> "xcl"
            else -> "zip"
        }
        var name = "${base}_packed.$ext"
        var n = 1
        while (outDir.findFile(name) != null) {
            name = "${base}_packed_$n.$ext"; n++
        }
        val outDoc = outDir.createFile("application/octet-stream", name)
            ?: throw IllegalStateException("Cannot create output file")

        var tmp: File? = null
        try {
            val baseSink: Sink = if (format == Format.SEVENZ) {
                val estimate = if (item.kind == Kind.FOLDER) 0L else DocumentFile.fromSingleUri(ctx, item.uri)?.length() ?: 0L
                if (estimate > 0L) {
                    val free = android.os.StatFs(ctx.cacheDir.absolutePath).availableBytes
                    require(free > estimate + 32L * 1024 * 1024) { "Insufficient temporary storage for 7z output staging" }
                }
                val f = File(ctx.cacheDir, "job_${System.nanoTime()}.7z")
                tmp = f
                SevenZSink(f, if (maximum) 7 else 6, check)
            } else {
                val os = resolver.openOutputStream(outDoc.uri, "w")
                    ?: throw IllegalStateException("Cannot open output")
                ZipSink(os, if (maximum) 9 else 6, check)
            }
            val sink: Sink = if (cleanJs) JsSink(baseSink) else baseSink

            var inBytes = 0L
            sink.use { s ->
                when (item.kind) {
                    Kind.FOLDER -> {
                        val root = DocumentFile.fromTreeUri(ctx, item.uri)
                            ?: throw IllegalStateException("Cannot open folder")
                        inBytes = addFolder(root, item.name + "/", s, resolver, outDoc.uri, check, progress)
                    }
                    Kind.ARCHIVE -> {
                        inBytes = DocumentFile.fromSingleUri(ctx, item.uri)?.length() ?: 0L
                        // Random access handles huge and Zip64 archives; streaming is the fallback.
                        if (!copyZipRandomAccess(ctx, item.uri, s, check, progress)) {
                            copyZipStreaming(resolver, item.uri, s, check, progress)
                        }
                    }
                    Kind.FILE -> {
                        val len = DocumentFile.fromSingleUri(ctx, item.uri)?.length() ?: 0L
                        inBytes = len
                        var optimized: File? = null
                        try {
                            if (optimizeMedia) {
                                val free = android.os.StatFs(ctx.cacheDir.absolutePath).availableBytes
                                if (len > 0L && free > len * 2L + 32L * 1024 * 1024) {
                                val source = File(ctx.cacheDir, "media_src_${System.nanoTime()}")
                                val target = File(ctx.cacheDir, "media_opt_${System.nanoTime()}")
                                try {
                                    (resolver.openInputStream(item.uri) ?: throw IllegalStateException("Cannot read media")).use { ins -> source.outputStream().use { ins.copyTo(it, BUF) } }
                                    if (MediaOptimizer.optimize(source, target, item.name.substringAfterLast('.', ""))) optimized = target
                                    else target.delete()
                                } finally { source.delete() }
                                }
                            }
                            val chosen = optimized
                            if (chosen != null) chosen.inputStream().use { s.addEntry(item.name, BufferedInputStream(it, BUF), chosen.length(), progress) }
                            else (resolver.openInputStream(item.uri) ?: throw IllegalStateException("Cannot read input file: ${item.name}")).use {
                                s.addEntry(item.name, BufferedInputStream(it, BUF), len, progress)
                            }
                        } finally { optimized?.delete() }
                    }
                }
            }

            tmp?.let { f ->
                f.inputStream().use { i ->
                    (resolver.openOutputStream(outDoc.uri, "w")
                        ?: throw IllegalStateException("Cannot open output")).use { o ->
                        i.copyTo(o, BUF)
                    }
                }
            }
            return Result(inBytes, outDoc.length())
        } catch (t: Throwable) {
            try { outDoc.delete() } catch (_: Exception) {}
            throw t
        } finally {
            tmp?.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun copyZipRandomAccess(ctx: Context, uri: Uri, sink: Sink, check: () -> Unit, progress: (Long) -> Unit): Boolean {
        val pfd = try {
            ctx.contentResolver.openFileDescriptor(uri, "r")
        } catch (e: Exception) {
            null
        } ?: return false
        pfd.use {
            val zf = try {
                ZipFile(FileInputStream(it.fileDescriptor).channel)
            } catch (e: Exception) {
                return false
            }
            zf.use { z ->
                val en = z.entries
                while (en.hasMoreElements()) {
                    check()
                    val e = en.nextElement()
                    if (e.isDirectory) continue
                    z.getInputStream(e).use { ins -> sink.addEntry(e.name, ins, e.size, progress) }
                }
            }
        }
        return true
    }

    private fun copyZipStreaming(resolver: ContentResolver, uri: Uri, sink: Sink, check: () -> Unit, progress: (Long) -> Unit) {
        val raw = resolver.openInputStream(uri) ?: throw IllegalStateException("Cannot open file")
        ZipInputStream(BufferedInputStream(raw, BUF)).use { zin ->
            var e = zin.nextEntry
            var entries = 0
            while (e != null) {
                check()
                entries++
                if (!e.isDirectory) sink.addEntry(e.name, zin, if (e.size >= 0) e.size else -1L, progress)
                e = zin.nextEntry
            }
            if (entries == 0) throw IllegalArgumentException("Input is not a readable ZIP archive")
        }
    }

    private fun addFolder(
        dir: DocumentFile,
        prefix: String,
        sink: Sink,
        resolver: ContentResolver,
        outputUri: Uri,
        check: () -> Unit,
        progress: (Long) -> Unit
    ): Long {
        var total = 0L
        for (f in dir.listFiles()) {
            check()
            // The output file is created before traversal; never include it in its own archive.
            if (f.uri == outputUri) continue
            val nm = f.name ?: continue
            if (f.isDirectory) {
                total += addFolder(f, "$prefix$nm/", sink, resolver, outputUri, check, progress)
            } else {
                val len = f.length()
                total += len
                (resolver.openInputStream(f.uri)
                    ?: throw IllegalStateException("Cannot read input file: ${f.name}")).use {
                    sink.addEntry("$prefix$nm", BufferedInputStream(it, BUF), len, progress)
                }
            }
        }
        return total
    }
}
