package com.bulkcompress.app

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Streaming archive extraction with traversal and collision protection. */
object Extractor {
    private const val BUFFER = 64 * 1024

    fun extract(ctx: Context, uri: Uri, name: String, destination: DocumentFile,
                check: () -> Unit, progress: (Long) -> Unit): Long {
        val resolver = ctx.contentResolver
        val lower = name.lowercase()
        var total = 0L
        val used = HashSet<String>()
        fun writeEntry(raw: String, input: InputStream, directory: Boolean = false) {
            check()
            var cleaned = raw.replace('\\', '/').trimEnd('/')
            while (cleaned.startsWith("./")) cleaned = cleaned.removePrefix("./")
            if (cleaned.isBlank() || cleaned == ".") { require(directory) { "Empty archive entry name" }; return }
            val safe = safeArchivePath(cleaned)
            require(used.add(safe.lowercase())) { "Duplicate or case-colliding path: $safe" }
            var parent = destination
            val parts = safe.split('/')
            for (part in parts.dropLast(1)) {
                parent = parent.findFile(part) ?: parent.createDirectory(part)
                    ?: throw IllegalStateException("Cannot create directory: $part")
                require(parent.isDirectory) { "File/directory path conflict: $part" }
            }
            if (directory) {
                if (parent.findFile(parts.last()) == null) parent.createDirectory(parts.last())
                return
            }
            require(parent.findFile(parts.last()) == null) { "Output already exists: $safe" }
            val out = parent.createFile("application/octet-stream", parts.last())
                ?: throw IllegalStateException("Cannot create output: $safe")
            try {
                resolver.openOutputStream(out.uri, "w")?.use { os ->
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        check()
                        val n = input.read(buffer)
                        if (n < 0) break
                        os.write(buffer, 0, n); total += n; progress(total)
                    }
                } ?: throw IllegalStateException("Cannot open output: $safe")
            } catch (t: Throwable) { out.delete(); throw t }
        }

        when {
            lower.endsWith(".zip") || lower.endsWith(".xcl") -> {
                val raw = resolver.openInputStream(uri) ?: error("Cannot open archive")
                ZipInputStream(BufferedInputStream(raw, BUFFER)).use { z ->
                    var count = 0
                    while (true) {
                        check(); val e = z.nextEntry ?: break; count++
                        writeEntry(e.name, z, e.isDirectory)
                        z.closeEntry()
                    }
                    require(count > 0) { "No ZIP entries found" }
                }
            }
            lower.endsWith(".7z") -> withTemp(ctx, resolver, uri, ".7z") { file ->
                SevenZFile.builder().setFile(file).get().use { z ->
                    while (true) {
                        check(); val e = z.nextEntry ?: break
                        if (e.isDirectory) writeEntry(e.name, ByteArray(0).inputStream(), true)
                        else {
                            val stream = object : InputStream() {
                                override fun read(): Int = z.read()
                                override fun read(b: ByteArray, off: Int, len: Int): Int = z.read(b, off, len)
                            }
                            writeEntry(e.name, stream)
                        }
                    }
                }
            }
            lower.endsWith(".tar") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ||
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") || lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> {
                val raw = resolver.openInputStream(uri) ?: error("Cannot open archive")
                val decoded = when {
                    lower.endsWith(".gz") || lower.endsWith(".tgz") -> GzipCompressorInputStream(BufferedInputStream(raw), true)
                    lower.endsWith(".bz2") || lower.endsWith(".tbz2") -> BZip2CompressorInputStream(BufferedInputStream(raw), true)
                    lower.endsWith(".xz") || lower.endsWith(".txz") -> XZInputStream(BufferedInputStream(raw))
                    else -> raw
                }
                TarArchiveInputStream(BufferedInputStream(decoded)).use { tar ->
                    while (true) {
                        check(); val e = tar.nextEntry ?: break
                        require(!e.isSymbolicLink && !e.isLink) { "Links and sparse TAR entries are not supported" }
                        writeEntry(e.name, tar, e.isDirectory)
                    }
                }
            }
            lower.endsWith(".gz") || lower.endsWith(".gzip") || lower.endsWith(".bz2") || lower.endsWith(".xz") -> {
                val raw = resolver.openInputStream(uri) ?: error("Cannot open compressed file")
                val decoded = when {
                    lower.endsWith(".gz") || lower.endsWith(".gzip") -> GzipCompressorInputStream(BufferedInputStream(raw), true)
                    lower.endsWith(".bz2") -> BZip2CompressorInputStream(BufferedInputStream(raw), true)
                    else -> XZInputStream(BufferedInputStream(raw))
                }
                val outName = name.substringBeforeLast('.')
                writeEntry(outName, decoded)
                decoded.close()
            }
            else -> throw IllegalArgumentException("Unsupported extraction format: $name")
        }
        return total
    }

    private inline fun withTemp(ctx: Context, resolver: ContentResolver, uri: Uri, suffix: String, block: (File) -> Unit) {
        val f = File(ctx.cacheDir, "extract_${System.nanoTime()}$suffix")
        try {
            val expected = androidx.documentfile.provider.DocumentFile.fromSingleUri(ctx, uri)?.length() ?: -1L
            if (expected > 0) {
                val stat = android.os.StatFs(ctx.cacheDir.absolutePath)
                require(stat.availableBytes > expected + 32L * 1024 * 1024) { "Insufficient temporary storage for 7z extraction" }
            }
            resolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it, BUFFER) } }
                ?: error("Cannot read archive")
            block(f)
        } finally { f.delete() }
    }
}
