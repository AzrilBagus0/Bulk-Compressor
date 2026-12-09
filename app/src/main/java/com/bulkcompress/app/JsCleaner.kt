package com.bulkcompress.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.SequenceInputStream

/**
 * Conservative JS cleanup: removes comments, blank lines, indentation and trailing spaces.
 * Never joins lines (so automatic semicolon insertion keeps working).
 * Returns null when it is not sure about the file; the caller then keeps the original.
 */
object JsCleaner {
    private val regexAfter = setOf(
        "(", ",", "=", ":", "[", "!", "&", "|", "?", "{", "}", ";", "+", "-", "*", "%", "<", ">", "~", "^",
        "return", "typeof", "instanceof", "in", "of", "new", "delete", "void", "throw", "case", "do", "else",
        "yield", "await", ""
    )

    private fun isIdent(c: Char) = c.isLetterOrDigit() || c == '_' || c == '$' || c.code > 127

    fun clean(src: String): String? {
        val n = src.length
        val out = StringBuilder(n)
        var i = 0
        var lastTok = ""
        var braceDepth = 0
        val tpl = ArrayList<Int>()
        var atLineStart = true

        fun trimTrailing() {
            while (out.isNotEmpty() && (out.last() == ' ' || out.last() == '\t')) out.setLength(out.length - 1)
        }
        fun newline() {
            trimTrailing()
            if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
            atLineStart = true
        }

        // copies template text; returns false on error. Sets i after closing ` or after ${
        fun templateChunk(): Boolean {
            while (i < n) {
                val c = src[i]
                if (c == '\\') {
                    if (i + 1 >= n) return false
                    out.append(c).append(src[i + 1]); i += 2
                } else if (c == '`') {
                    out.append(c); i++; lastTok = "`"; return true
                } else if (c == '$' && i + 1 < n && src[i + 1] == '{') {
                    out.append("${'$'}{"); i += 2
                    tpl.add(braceDepth)
                    lastTok = "("
                    return true
                } else {
                    out.append(c); i++
                }
            }
            return false
        }

        while (i < n) {
            val c = src[i]
            when {
                c == '\r' -> i++
                c == '\n' -> { newline(); i++ }
                c == ' ' || c == '\t' -> {
                    if (!atLineStart && out.isNotEmpty() && out.last() != ' ' && out.last() != '\t') out.append(' ')
                    i++
                }
                c == '/' && i + 1 < n && src[i + 1] == '/' -> {
                    while (i < n && src[i] != '\n') i++
                }
                c == '/' && i + 1 < n && src[i + 1] == '*' -> {
                    val end = src.indexOf("*/", i + 2)
                    if (end < 0) return null
                    val body = src.substring(i, end + 2)
                    val keep = body.startsWith("/*!") || body.contains("@license") || body.contains("@preserve")
                    if (keep) {
                        out.append(body); atLineStart = false
                    } else if (body.contains('\n')) {
                        newline()
                    } else if (out.isNotEmpty() && out.last() != ' ' && out.last() != '\n' && out.last() != '\t') {
                        out.append(' ')
                    }
                    i = end + 2
                }
                c == '"' || c == '\'' -> {
                    atLineStart = false
                    out.append(c); i++
                    var closed = false
                    while (i < n) {
                        val d = src[i]
                        if (d == '\\') {
                            if (i + 1 >= n) return null
                            out.append(d).append(src[i + 1]); i += 2
                            if (src[i - 1] == '\r' && i < n && src[i] == '\n') { out.append('\n'); i++ }
                        } else if (d == '\n') {
                            return null
                        } else {
                            out.append(d); i++
                            if (d == c) { closed = true; break }
                        }
                    }
                    if (!closed) return null
                    lastTok = "\""
                }
                c == '`' -> {
                    atLineStart = false
                    out.append(c); i++
                    if (!templateChunk()) return null
                }
                c == '/' -> {
                    atLineStart = false
                    if (lastTok in regexAfter) {
                        out.append(c); i++
                        var inClass = false
                        var closed = false
                        while (i < n) {
                            val d = src[i]
                            if (d == '\n') return null
                            if (d == '\\') {
                                if (i + 1 >= n) return null
                                out.append(d).append(src[i + 1]); i += 2; continue
                            }
                            out.append(d); i++
                            if (d == '[') inClass = true
                            else if (d == ']') inClass = false
                            else if (d == '/' && !inClass) { closed = true; break }
                        }
                        if (!closed) return null
                        lastTok = ")"
                    } else {
                        out.append(c); i++; lastTok = "/"
                    }
                }
                isIdent(c) -> {
                    atLineStart = false
                    val s = i
                    while (i < n && isIdent(src[i])) i++
                    lastTok = src.substring(s, i)
                    out.append(lastTok)
                }
                else -> {
                    atLineStart = false
                    if (c == '{') braceDepth++
                    if (c == '}') {
                        if (tpl.isNotEmpty() && tpl.last() == braceDepth) {
                            tpl.removeAt(tpl.size - 1)
                            out.append('}'); i++
                            if (!templateChunk()) return null
                            continue
                        }
                        braceDepth--
                        if (braceDepth < 0) return null
                    }
                    out.append(c); i++
                    lastTok = c.toString()
                }
            }
        }
        if (tpl.isNotEmpty() || braceDepth != 0) return null
        trimTrailing()
        return out.toString()
    }
}

/** Wraps a sink and cleans .js entries (only small ones, so memory stays low). */
class JsSink(private val inner: Sink) : Sink {
    private val limit = 8 * 1024 * 1024

    override fun addEntry(path: String, input: InputStream, size: Long, onBytes: (Long) -> Unit) {
        if (!path.endsWith(".js", ignoreCase = true) || size > limit) {
            inner.addEntry(path, input, size, onBytes); return
        }
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(1 shl 16)
        var tooBig = false
        while (true) {
            val r = input.read(buf)
            if (r < 0) break
            bos.write(buf, 0, r)
            onBytes(r.toLong())
            if (bos.size() > limit) { tooBig = true; break }
        }
        val head = bos.toByteArray()
        if (tooBig) {
            inner.addEntry(path, SequenceInputStream(ByteArrayInputStream(head), input), -1L); return
        }
        val text = String(head, Charsets.UTF_8)
        val lossless = text.toByteArray(Charsets.UTF_8).contentEquals(head)
        val cleaned = if (lossless) JsCleaner.clean(text) else null
        val data = if (cleaned != null && cleaned.length < text.length) cleaned.toByteArray(Charsets.UTF_8) else head
        inner.addEntry(path, ByteArrayInputStream(data), data.size.toLong())
    }

    override fun close() = inner.close()
}
