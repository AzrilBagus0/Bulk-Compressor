package com.bulkcompress.app

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.cancellation.CancellationException

fun fmtSize(b: Long): String {
    if (b < 1024) return "$b B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = b.toDouble(); var i = -1
    while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
    return String.format(Locale.US, "%.1f %s", v, units[i])
}

/** Outlives the activity so jobs keep running when the app is closed from recents. */
object AppScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val items = mutableStateListOf<Item>()
    var outUri by mutableStateOf<Uri?>(null)
    var outName by mutableStateOf("")
    var format by mutableStateOf(Format.ZIP)
    var maximum by mutableStateOf(false)
    var cleanJs by mutableStateOf(false)
    var optimizeMedia by mutableStateOf(true)
    var running by mutableStateOf(false)
    var summary by mutableStateOf("")
    var crash by mutableStateOf<String?>(null)
    var extracting by mutableStateOf(false)
    var paused by mutableStateOf(false)
    var progressBytes by mutableStateOf(0L)
    var progressTotal by mutableStateOf(0L)
    var speedBytesPerSec by mutableStateOf(0L)
    var etaSeconds by mutableStateOf<Long?>(null)
    private val pauseLock = Object()
    private var lastProgressAt = 0L
    private var lastProgressBytes = 0L

    private var job: Job? = null
    private var nextId = 1L
    private val ctx get() = getApplication<Application>()
    private val prefs = app.getSharedPreferences("p", 0)

    fun dismissCrash() {
        File(ctx.filesDir, "crash.txt").delete()
        crash = null
    }

    init {
        val cf = File(app.filesDir, "crash.txt")
        if (cf.exists()) crash = try { cf.readText().take(4000) } catch (_: Throwable) { null }
        prefs.getString("out", null)?.let { s ->
            val uri = Uri.parse(s)
            val ok = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
            if (ok) { outUri = uri; outName = DocumentFile.fromTreeUri(ctx, uri)?.name ?: "" }
        }
        restoreQueue()
    }

    fun addFolder(uri: Uri) {
        if (items.any { it.uri == uri }) return
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Keep the provider's current-session grant; the picker may not offer persistence.
        }
        val name = DocumentFile.fromTreeUri(ctx, uri)?.name ?: "folder"
        items.add(Item(nextId++, uri, name, Kind.FOLDER)); persistQueue()
    }

    fun addFiles(uris: List<Uri>) {
        for (u in uris) {
            if (items.any { it.uri == u }) continue
            try {
                ctx.contentResolver.takePersistableUriPermission(
                    u, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Some document providers issue non-persistable grants; current-session access may still work.
            }
            val name = DocumentFile.fromSingleUri(ctx, u)?.name ?: "file"
            val lower = name.lowercase()
            // Detect by signature, not extension alone. The supplied CompatibilityPatch.xcl
            // is a standard ZIP container with XCL-specific files inside it.
            val isZip = try {
                ctx.contentResolver.openInputStream(u)?.use { input ->
                    val header = ByteArray(4)
                    var offset = 0
                    while (offset < header.size) {
                        val count = input.read(header, offset, header.size - offset)
                        if (count <= 0) break
                        offset += count
                    }
                    offset == 4 && isZipContainerSignature(header)
                } ?: false
            } catch (_: Throwable) { false }
            val archiveExt = listOf(".zip", ".xcl", ".7z", ".tar", ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz", ".gz", ".gzip", ".bz2", ".xz")
            val kind = if ((lower.endsWith(".zip") || lower.endsWith(".xcl")) && isZip ||
                archiveExt.any { lower.endsWith(it) }) Kind.ARCHIVE else Kind.FILE
            items.add(Item(nextId++, u, name, kind))
        }
        persistQueue()
    }

    fun setOut(uri: Uri) {
        ctx.contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs.edit().putString("out", uri.toString()).apply()
        outUri = uri
        outName = DocumentFile.fromTreeUri(ctx, uri)?.name ?: ""
    }

    fun remove(item: Item) { items.removeAll { it.id == item.id }; persistQueue() }
    fun clearDone() { items.removeAll { it.done }; persistQueue() }

    fun pause() { paused = true }
    fun resume() { synchronized(pauseLock) { paused = false; pauseLock.notifyAll() } }
    fun cancel() { resume(); job?.cancel() }

    private fun checkActive() {
        job?.let { it.ensureActive() }
        synchronized(pauseLock) {
            while (paused) { job?.ensureActive(); pauseLock.wait(500) }
        }
        job?.ensureActive()
    }

    private fun persistQueue() {
        val arr = JSONArray()
        items.forEach { item -> arr.put(JSONObject().put("uri", item.uri.toString()).put("name", item.name)
            .put("kind", item.kind.name).put("done", item.done)) }
        prefs.edit().putString("queue", arr.toString()).apply()
    }

    private fun restoreQueue() {
        val raw = prefs.getString("queue", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i); val uri = Uri.parse(o.getString("uri"))
                val granted = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                if (!granted) continue
                val kind = runCatching { Kind.valueOf(o.getString("kind")) }.getOrDefault(Kind.FILE)
                items.add(Item(nextId++, uri, o.getString("name"), kind,
                    status = if (o.optBoolean("done")) "Completed previously" else "Recovered - ready to retry",
                    done = o.optBoolean("done")))
            }
        } catch (_: Throwable) { prefs.edit().remove("queue").apply() }
    }

    private fun updateProgress(bytes: Long, total: Long = 0L) {
        val now = System.currentTimeMillis()
        if (lastProgressAt > 0 && now > lastProgressAt) {
            val delta = bytes - lastProgressBytes
            speedBytesPerSec = (delta.coerceAtLeast(0) * 1000L / (now - lastProgressAt)).coerceAtLeast(0)
        }
        progressBytes = bytes; progressTotal = total
        etaSeconds = if (speedBytesPerSec > 0 && total > bytes) (total - bytes) / speedBytesPerSec else null
        lastProgressAt = now; lastProgressBytes = bytes
    }

    fun start() {
        val out = outUri ?: return
        val outDir = DocumentFile.fromTreeUri(ctx, out) ?: return
        running = true; paused = false; summary = ""; extracting = false
        progressBytes = 0; progressTotal = if (items.filter { !it.done }.all { it.kind == Kind.FILE }) items.filter { !it.done }.sumOf { DocumentFile.fromSingleUri(ctx, it.uri)?.length()?.coerceAtLeast(0L) ?: 0L } else 0L; speedBytesPerSec = 0; etaSeconds = null
        CompressService.start(ctx)
        job = AppScope.scope.launch {
            var totalIn = 0L; var totalOut = 0L; var okCount = 0
            try {
                for (i in items.indices) {
                    val item = items[i]; if (item.done) continue
                    items[i] = item.copy(status = "Working...")
                    try {
                        val r = Compressor.compress(ctx, item, outDir, format, maximum, cleanJs, optimizeMedia, { checkActive() }) { delta -> updateProgress(progressBytes + delta, progressTotal) }
                        val delta = if (r.inBytes > 0) 100.0 * (r.inBytes - r.outBytes).toDouble() / r.inBytes else 0.0
                        val outcome = when { delta > 0 -> String.format(Locale.US, "%.1f%% smaller", delta)
                            delta < 0 -> String.format(Locale.US, "%.1f%% larger", -delta); else -> "same size" }
                        items[i] = item.copy(status = "${fmtSize(r.inBytes)} -> ${fmtSize(r.outBytes)} ($outcome)",
                            inBytes = r.inBytes, outBytes = r.outBytes, done = true)
                        totalIn += r.inBytes; totalOut += r.outBytes; okCount++; persistQueue()
                    } catch (e: CancellationException) { items[i] = item.copy(status = "Cancelled"); throw e }
                    catch (e: Throwable) { items[i] = item.copy(status = "Error: " + friendly(e)) }
                }
                summary = "Finished $okCount item(s): ${fmtSize(totalIn)} -> ${fmtSize(totalOut)}"
            } finally { running = false; paused = false; persistQueue(); CompressService.stop(ctx) }
        }
    }

    fun extractSelected() {
        val out = outUri ?: return
        val destination = DocumentFile.fromTreeUri(ctx, out) ?: return
        val selected = items.filter { !it.done && it.kind == Kind.ARCHIVE }
        if (selected.isEmpty()) { summary = "Select a supported archive first"; return }
        running = true; extracting = true; paused = false; summary = ""
        progressBytes = 0; progressTotal = 0; speedBytesPerSec = 0; etaSeconds = null
        CompressService.start(ctx)
        job = AppScope.scope.launch {
            var count = 0
            try {
                for (item in selected) {
                    try {
                        var last = 0L; lastProgressAt = 0
                        val extracted = Extractor.extract(ctx, item.uri, item.name, destination,
                            check = { checkActive() }, progress = { bytes -> updateProgress(bytes); last = bytes })
                        val idx = items.indexOfFirst { it.id == item.id }
                        if (idx >= 0) items[idx] = item.copy(status = "Extracted ${fmtSize(extracted)}", done = true)
                        count++; persistQueue()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Throwable) {
                        val idx = items.indexOfFirst { it.id == item.id }
                        if (idx >= 0) items[idx] = item.copy(status = "Extraction error: ${friendly(e)}")
                    }
                }
                summary = "Extracted $count archive(s)"
            } finally { running = false; extracting = false; paused = false; persistQueue(); CompressService.stop(ctx) }
        }
    }

    private fun friendly(e: Throwable): String {
        val m = e.message ?: e.javaClass.simpleName
        return when {
            e is OutOfMemoryError -> "Out of memory. Turn off Maximum and try again."
            m.contains("ENOSPC") || m.contains("No space", true) ->
                "Not enough free space (7z needs temporary space). Free some storage."
            else -> m
        }
    }
}
