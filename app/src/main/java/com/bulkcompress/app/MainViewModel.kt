package com.bulkcompress.app

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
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
    val photos = mutableStateListOf<Uri>()
    var photoQuality by mutableStateOf(88)
    var photoFormat by mutableStateOf("JPEG")
    var maxDimension by mutableStateOf(0)
    var cropRatio by mutableStateOf("Original")
    // Normalized freeform crop edges (percent of the post-orientation, post-preset image).
    var cropLeft by mutableStateOf(0f)
    var cropTop by mutableStateOf(0f)
    var cropRight by mutableStateOf(100f)
    var cropBottom by mutableStateOf(100f)
    var photoBusy by mutableStateOf(false)
    var photoSummary by mutableStateOf("")
    var previewBefore by mutableStateOf<Bitmap?>(null)
    var previewAfter by mutableStateOf<Bitmap?>(null)
    var previewBeforeLabel by mutableStateOf("")
    var previewAfterLabel by mutableStateOf("")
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

    fun addPhotos(uris: List<Uri>) {
        uris.forEach { uri ->
            if (uri !in photos) {
                try { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                catch (_: SecurityException) { }
                photos.add(uri)
            }
        }
        photoSummary = "${photos.size} photo(s) selected"
        photos.firstOrNull()?.let { loadBeforePreview(it) }
    }

    private fun loadBeforePreview(uri: Uri) {
        AppScope.scope.launch {
            val bitmap = runCatching {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                var sample = 1
                while (maxOf(options.outWidth, options.outHeight) / (sample * 2) > 640) sample *= 2
                val decode = BitmapFactory.Options().apply { inSampleSize = sample }
                ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decode) }
            }.getOrNull()
            previewBefore = bitmap
            previewBeforeLabel = DocumentFile.fromSingleUri(ctx, uri)?.name ?: "Original"
            previewAfter = null
            previewAfterLabel = "Not processed yet"
        }
    }

    fun removePhoto(uri: Uri) { photos.remove(uri) }

    fun compressPhotos() {
        val out = outUri ?: run { photoSummary = "Choose an output folder first"; return }
        val output = DocumentFile.fromTreeUri(ctx, out) ?: run { photoSummary = "Output folder is unavailable"; return }
        if (photos.isEmpty()) { photoSummary = "Select photos first"; return }
        if (photoBusy) return
        photoBusy = true
        photoSummary = "Preparing photo compression…"
        val selected = photos.toList()
        val quality = photoQuality
        val selectedFormat = photoFormat
        val selectedMaxDimension = maxDimension
        val selectedCropRatio = cropRatio
        val selectedCropLeft = cropLeft
        val selectedCropTop = cropTop
        val selectedCropRight = cropRight
        val selectedCropBottom = cropBottom
        AppScope.scope.launch {
            var success = 0
            var failed = 0
            var before = 0L
            var after = 0L
            try {
                selected.forEachIndexed { index, uri ->
                    try {
                        val sourceName = DocumentFile.fromSingleUri(ctx, uri)?.name ?: "photo_${index + 1}"
                        // Read EXIF and image bounds using separate streams; never load the entire
                        // compressed source file into a ByteArray just to decode it.
                        val orientation = try {
                            ctx.contentResolver.openInputStream(uri)?.use { exifStream ->
                                ExifInterface(exifStream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                            } ?: ExifInterface.ORIENTATION_NORMAL
                        } catch (_: Throwable) { ExifInterface.ORIENTATION_NORMAL }
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalStateException("Cannot read image dimensions: $sourceName")
                        val sample = if (selectedMaxDimension > 0) {
                            var factor = 1
                            while (maxOf(bounds.outWidth, bounds.outHeight) / (factor * 2) >= selectedMaxDimension) factor *= 2
                            factor
                        } else 1
                        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
                        var bitmap = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOptions) }
                            ?: throw IllegalStateException("Cannot decode $sourceName")
                        try {
                            val matrix = Matrix().apply { when (orientation) {
                                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                            } }
                            if (!matrix.isIdentity) { val corrected = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true); if (corrected !== bitmap) { bitmap.recycle(); bitmap = corrected } }
                            val ratio = when (selectedCropRatio) {
                                "1:1" -> 1f; "4:3" -> 4f / 3f; "16:9" -> 16f / 9f
                                "3:2" -> 3f / 2f; "9:16" -> 9f / 16f; else -> 0f
                            }
                            if (ratio > 0f) {
                                val current = bitmap.width.toFloat() / bitmap.height.toFloat()
                                val cropWidth = if (current > ratio) (bitmap.height * ratio).toInt().coerceAtLeast(1) else bitmap.width
                                val cropHeight = if (current > ratio) bitmap.height else (bitmap.width / ratio).toInt().coerceAtLeast(1)
                                val cropped = Bitmap.createBitmap(bitmap, (bitmap.width - cropWidth) / 2, (bitmap.height - cropHeight) / 2, cropWidth, cropHeight)
                                if (cropped !== bitmap) bitmap.recycle()
                                bitmap = cropped
                            }
                            // Apply the user's adjustable crop rectangle after the aspect-ratio preset.
                            val left = (bitmap.width * (selectedCropLeft / 100f)).toInt().coerceIn(0, bitmap.width - 1)
                            val top = (bitmap.height * (selectedCropTop / 100f)).toInt().coerceIn(0, bitmap.height - 1)
                            val right = (bitmap.width * (selectedCropRight / 100f)).toInt().coerceIn(left + 1, bitmap.width)
                            val bottom = (bitmap.height * (selectedCropBottom / 100f)).toInt().coerceIn(top + 1, bitmap.height)
                            if (left != 0 || top != 0 || right != bitmap.width || bottom != bitmap.height) {
                                val cropped = Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
                                if (cropped !== bitmap) bitmap.recycle()
                                bitmap = cropped
                            }
                            if (selectedMaxDimension > 0 && maxOf(bitmap.width, bitmap.height) > selectedMaxDimension) { val scale = selectedMaxDimension.toFloat()/maxOf(bitmap.width, bitmap.height); val resized = Bitmap.createScaledBitmap(bitmap, (bitmap.width*scale).toInt().coerceAtLeast(1), (bitmap.height*scale).toInt().coerceAtLeast(1), true); bitmap.recycle(); bitmap = resized }
                            val base = sourceName.substringBeforeLast('.', sourceName)
                            val ext = when(selectedFormat) { "PNG" -> "png"; "WEBP" -> "webp"; else -> "jpg" }
                            var name = "${base}_compressed.$ext"
                            var suffix = 1
                            while (output.findFile(name) != null) { name = "${base}_compressed_$suffix.$ext"; suffix++ }
                            val target = output.createFile(when(selectedFormat) { "PNG" -> "image/png"; "WEBP" -> "image/webp"; else -> "image/jpeg" }, name) ?: throw IllegalStateException("Cannot create output for $sourceName")
                            val written = try {
                                ctx.contentResolver.openOutputStream(target.uri, "w")?.use { stream ->
                                    val format = when(selectedFormat) { "PNG" -> Bitmap.CompressFormat.PNG; "WEBP" -> if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP; else -> Bitmap.CompressFormat.JPEG }; if (!bitmap.compress(format, if (selectedFormat == "PNG") 100 else quality, stream)) throw IllegalStateException("JPEG encoder failed")
                                } ?: throw IllegalStateException("Cannot write $name")
                                true
                            } catch (t: Throwable) { target.delete(); throw t }
                            if (written) {
                                if (index == 0) {
                                    val preview = runCatching {
                                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                        ctx.contentResolver.openInputStream(target.uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                                        var samplePreview = 1
                                        while (maxOf(opts.outWidth, opts.outHeight) / (samplePreview * 2) > 640) samplePreview *= 2
                                        val decodePreview = BitmapFactory.Options().apply { inSampleSize = samplePreview }
                                        ctx.contentResolver.openInputStream(target.uri)?.use { BitmapFactory.decodeStream(it, null, decodePreview) }
                                    }.getOrNull()
                                    previewAfter = preview
                                    previewAfterLabel = name
                                }
                                val original = DocumentFile.fromSingleUri(ctx, uri)?.length()?.coerceAtLeast(0L) ?: 0L
                                before += original; after += target.length(); success++
                            }
                        } finally { bitmap.recycle() }
                    } catch (_: Throwable) { failed++ }
                    photoSummary = "Processed ${index + 1}/${selected.size} · $success saved · $failed failed"
                }
                photoSummary = "Completed: $success saved, $failed failed · ${fmtSize(before)} → ${fmtSize(after)}"
            } finally { photoBusy = false }
        }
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
