package com.bulkcompress.app

import java.io.File
import java.io.RandomAccessFile

/** Metadata-only media optimization. Encoded image/audio/video samples are never re-encoded. */
object MediaOptimizer {
    fun optimize(source: File, output: File, extension: String): Boolean {
        return try {
            when (extension.lowercase().removePrefix(".")) {
                "jpg", "jpeg" -> jpeg(source, output)
                "png" -> png(source, output)
                "mp3" -> mp3(source, output)
                "wav" -> wav(source, output)
                else -> return false
            }
            if (output.length() in 1 until source.length()) true else { output.delete(); false }
        } catch (_: Throwable) { output.delete(); false }
    }

    private fun jpeg(src: File, dst: File) {
        RandomAccessFile(src, "r").use { input -> dst.outputStream().buffered().use { out ->
            require(input.length() >= 4 && input.readUnsignedByte() == 0xff && input.readUnsignedByte() == 0xd8)
            out.write(byteArrayOf(0xff.toByte(), 0xd8.toByte()))
            while (input.filePointer < input.length()) {
                val markerStart = input.readUnsignedByte(); require(markerStart == 0xff)
                var marker = input.readUnsignedByte(); while (marker == 0xff) marker = input.readUnsignedByte()
                if (marker == 0xda || marker == 0xd9) {
                    out.write(0xff); out.write(marker)
                    val tail = ByteArray(65536)
                    while (true) { val n = input.read(tail); if (n < 0) break; out.write(tail, 0, n) }
                    break
                }
                val len = input.readUnsignedShort(); require(len >= 2 && input.filePointer + len - 2 <= input.length())
                val payload = ByteArray(len - 2); input.readFully(payload)
                // Remove EXIF/XMP (APP1), IPTC (APP13), and COM segments.
                // Preserve APP0, APP2 (ICC profiles), APP14 (Adobe color transforms),
                // and all other segments that may affect color interpretation/decoding.
                val metadata = marker == 0xe1 || marker == 0xed || marker == 0xfe
                if (!metadata) {
                    out.write(0xff)
                    out.write(marker)
                    out.write((len shr 8) and 255)
                    out.write(len and 255)
                    out.write(payload)
                }
            }
        } }
    }

    private fun png(src: File, dst: File) {
        RandomAccessFile(src, "r").use { f -> dst.outputStream().buffered().use { out ->
            val sig = ByteArray(8); f.readFully(sig); require(sig.contentEquals(byteArrayOf(137.toByte(),80,78,71,13,10,26,10)))
            out.write(sig)
            var ended = false
            while (f.filePointer + 12 <= f.length()) {
                val len = f.readInt(); require(len >= 0 && f.filePointer + len + 8 <= f.length())
                val typeBytes = ByteArray(4); f.readFully(typeBytes); val type = String(typeBytes, Charsets.US_ASCII)
                val chunk = ByteArray(len + 4); f.readFully(chunk) // data plus original CRC
                val metadata = type in setOf("tEXt", "zTXt", "iTXt", "tIME")
                if (!metadata) { writeInt(out, len); out.write(typeBytes); out.write(chunk) }
                if (type == "IEND") { ended = true; break }
            }
            require(ended) { "PNG has no IEND chunk" }
            if (f.filePointer < f.length()) { val tail = ByteArray((f.length() - f.filePointer).toInt()); f.readFully(tail); out.write(tail) }
        } }
    }

    private fun webp(src: File, dst: File) {
        RandomAccessFile(src, "r").use { f ->
            require(f.length() >= 12)
            val riff = ByteArray(4); f.readFully(riff); require(String(riff) == "RIFF")
            f.readInt(); val webp = ByteArray(4); f.readFully(webp); require(String(webp) == "WEBP")
            val chunks = ArrayList<Pair<ByteArray, ByteArray>>()
            while (f.filePointer + 8 <= f.length()) {
                val head = ByteArray(8); f.readFully(head); val type = String(head, 0, 4)
                val size = (head[4].toInt() and 255) or ((head[5].toInt() and 255) shl 8) or ((head[6].toInt() and 255) shl 16) or ((head[7].toInt() and 255) shl 24)
                require(size >= 0 && f.filePointer + size + (size and 1) <= f.length())
                val data = ByteArray(size + (size and 1)); f.readFully(data)
                if (type != "XMP ") chunks.add(head to data)
            }
            dst.outputStream().buffered().use { out ->
                out.write("RIFF".toByteArray()); writeLe32(out, 4 + chunks.sumOf { 8L + it.second.size }.toInt()); out.write("WEBP".toByteArray())
                chunks.forEach { (h, d) -> out.write(h); out.write(d) }
            }
        }
    }

    private fun mp3(src: File, dst: File) {
        RandomAccessFile(src, "r").use { f ->
            var start = 0L
            if (f.length() >= 10) {
                val h = ByteArray(10); f.readFully(h)
                if (String(h, 0, 3) == "ID3") {
                    val size = ((h[6].toInt() and 127) shl 21) or ((h[7].toInt() and 127) shl 14) or ((h[8].toInt() and 127) shl 7) or (h[9].toInt() and 127)
                    start = 10L + size + if ((h[5].toInt() and 0x10) != 0) 10 else 0
                }
            }
            var end = f.length()
            if (end - start >= 128) { f.seek(end - 128); val tag = ByteArray(3); f.readFully(tag); if (String(tag) == "TAG") end -= 128 }
            require(end > start)
            dst.outputStream().buffered().use { out -> f.seek(start); val b = ByteArray(65536); var left = end - start
                while (left > 0) { val n = f.read(b, 0, minOf(b.size.toLong(), left).toInt()); if (n < 0) break; out.write(b, 0, n); left -= n }
                require(left == 0L)
            }
        }
    }

    private fun wav(src: File, dst: File) {
        RandomAccessFile(src, "r").use { f -> dst.outputStream().buffered().use { out ->
            val head = ByteArray(12); f.readFully(head)
            require(String(head, 0, 4) == "RIFF" && String(head, 8, 4) == "WAVE")
            val chunks = ArrayList<Pair<ByteArray, ByteArray>>()
            while (f.filePointer + 8 <= f.length()) {
                val h = ByteArray(8); f.readFully(h); val id = String(h, 0, 4)
                val size = readLe32(h, 4); require(size >= 0 && f.filePointer + size + (size and 1) <= f.length())
                val data = ByteArray(size + (size and 1)); f.readFully(data)
                val remove = id == "LIST" && data.size >= 4 && String(data, 0, 4) == "INFO" || id == "iXML" || id == "ID3 "
                if (!remove) chunks.add(h to data)
            }
            val bodySize = chunks.sumOf { 8L + it.second.size }
            require(bodySize <= 0xffffffffL - 4)
            out.write("RIFF".toByteArray()); writeLe32(out, (bodySize + 4).toInt()); out.write("WAVE".toByteArray())
            chunks.forEach { (h, d) -> out.write(h); out.write(d) }
        } }
    }

    private fun writeInt(out: java.io.OutputStream, v: Int) { out.write(v ushr 24); out.write(v ushr 16); out.write(v ushr 8); out.write(v) }
    private fun writeLe32(out: java.io.OutputStream, v: Int) { out.write(v); out.write(v ushr 8); out.write(v ushr 16); out.write(v ushr 24) }
    private fun readLe32(b: ByteArray, o: Int): Int = (b[o].toInt() and 255) or ((b[o+1].toInt() and 255) shl 8) or ((b[o+2].toInt() and 255) shl 16) or ((b[o+3].toInt() and 255) shl 24)
}
