package com.bulkcompress.app

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val BrandBlue = Color(0xFF1769E0)
private val PaleBlue = Color(0xFFEAF2FF)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = BrandBlue, onPrimary = Color.White,
                primaryContainer = PaleBlue, onPrimaryContainer = Color(0xFF123D83),
                secondary = Color(0xFF52657F), background = Color(0xFFF6F8FC), surface = Color.White)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { BulkCompressorApp(vm) }
            }
        }
    }
}

@Composable
private fun BulkCompressorApp(vm: MainViewModel) {
    val activity = LocalContext.current as Activity
    DisposableEffect(vm.running, vm.photoBusy) {
        if (vm.running || vm.photoBusy) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addPhotos(it) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addFiles(it) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::addFolder) }
    val pickOut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { it?.let(vm::setOut) }
    var page by remember { mutableStateOf("Home") }
    Scaffold(bottomBar = {
        NavigationBar(containerColor = Color.White) {
            listOf("Home" to "⌂", "Archive tools" to "▤", "Settings" to "⚙").forEach { (name, glyph) ->
                NavigationBarItem(selected = page == name, onClick = { page = name }, icon = { Text(glyph) }, label = { Text(name) })
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().background(BrandBlue).statusBarsPadding().padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("BULK COMPRESSOR", color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(when (page) { "Home" -> "Photo compressor"; "Archive tools" -> "Files & archives"; else -> "Preferences" }, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                Text("BC", color = BrandBlue, modifier = Modifier.background(Color.White, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp), fontWeight = FontWeight.ExtraBold)
            }
            when (page) {
                "Home" -> PhotoHome(vm, pickPhotos, pickOut)
                "Archive tools" -> ArchiveHome(vm, pickFiles, pickFolder, pickOut)
                else -> SettingsPage(vm)
            }
        }
    }
}

@Composable
private fun PhotoHome(vm: MainViewModel, pickPhotos: androidx.activity.result.ActivityResultLauncher<Array<String>>, pickOut: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
        item {
            Text("Compress photos easily", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Reduce image file sizes and keep your originals untouched.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = BrandBlue), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("PHOTO SIZE REDUCER", color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("Make room for more memories", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("Select multiple images, choose quality, and save compressed copies.", color = Color.White)
                    Button(onClick = { pickPhotos.launch(arrayOf("image/*")) }, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = BrandBlue), modifier = Modifier.fillMaxWidth()) { Text("＋  Select photos") }
                }
            }
        }
        item { Text("Quick tools", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FeatureTile("▧", "Compress", "Bulk JPEG output", Modifier.weight(1f)) { pickPhotos.launch(arrayOf("image/*")) }
                FeatureTile("▦", "Batch", "Multiple images", Modifier.weight(1f)) { pickPhotos.launch(arrayOf("image/*")) }
            }
        }
        item {
            Card(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Compression quality", fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Smaller file"); Text("${vm.photoQuality}%", color = BrandBlue, fontWeight = FontWeight.Bold); Text("Higher quality") }
                    Slider(value = vm.photoQuality.toFloat(), onValueChange = { vm.photoQuality = it.toInt() }, valueRange = 45f..100f, enabled = !vm.photoBusy)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Small" to 65, "Medium" to 80, "Large" to 92, "Best" to 100).forEach { (label, value) ->
                            FilterChip(selected = vm.photoQuality == value, onClick = { vm.photoQuality = value }, label = { Text(label) }, enabled = !vm.photoBusy)
                        }
                    }
                    Text("Output format", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("JPEG", "PNG", "WEBP").forEach { f -> FilterChip(selected = vm.photoFormat == f, onClick = { vm.photoFormat = f }, label = { Text(f) }, enabled = !vm.photoBusy) }
                    }
                    Text("Maximum long edge", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Original" to 0, "2048 px" to 2048, "1600 px" to 1600, "1080 px" to 1080).forEach { (label, value) ->
                            FilterChip(selected = vm.maxDimension == value, onClick = { vm.maxDimension = value }, label = { Text(label) }, enabled = !vm.photoBusy)
                        }
                    }
                    Text("Crop aspect-ratio preset", fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Original", "1:1", "4:3", "16:9", "3:2", "9:16").forEach { ratio ->
                            FilterChip(selected = vm.cropRatio == ratio, onClick = { vm.cropRatio = ratio }, label = { Text(ratio) }, enabled = !vm.photoBusy)
                        }
                    }
                    Divider()
                    Text("Freeform crop boundaries", fontWeight = FontWeight.Bold)
                    Text("Adjust each edge from 0% to 90%. The crop is applied after the selected aspect-ratio preset.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Left · ${vm.cropLeft.toInt()}%")
                    Slider(value = vm.cropLeft, onValueChange = { vm.cropLeft = it.coerceAtMost(vm.cropRight - 10f) }, valueRange = 0f..90f, enabled = !vm.photoBusy)
                    Text("Top · ${vm.cropTop.toInt()}%")
                    Slider(value = vm.cropTop, onValueChange = { vm.cropTop = it.coerceAtMost(vm.cropBottom - 10f) }, valueRange = 0f..90f, enabled = !vm.photoBusy)
                    Text("Right edge · ${vm.cropRight.toInt()}%")
                    Slider(value = vm.cropRight, onValueChange = { vm.cropRight = it.coerceAtLeast(vm.cropLeft + 10f) }, valueRange = 10f..100f, enabled = !vm.photoBusy)
                    Text("Bottom edge · ${vm.cropBottom.toInt()}%")
                    Slider(value = vm.cropBottom, onValueChange = { vm.cropBottom = it.coerceAtLeast(vm.cropTop + 10f) }, valueRange = 10f..100f, enabled = !vm.photoBusy)
                    TextButton(onClick = { vm.cropLeft = 0f; vm.cropTop = 0f; vm.cropRight = 100f; vm.cropBottom = 100f }) { Text("Reset crop boundaries") }
                    Text("Crop presets are centered; freeform boundaries further trim the selected frame. JPEG quality controls JPEG output; PNG is lossless. Cropping and resizing change image dimensions.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Before & after preview", fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Original", style = MaterialTheme.typography.labelMedium)
                            vm.previewBefore?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().height(120.dp)) }
                                ?: Text("Select a photo", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(vm.previewBeforeLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Compressed", style = MaterialTheme.typography.labelMedium)
                            vm.previewAfter?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().height(120.dp)) }
                                ?: Text("Run compression to preview", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(vm.previewAfterLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Selected photos · ${vm.photos.size}", fontWeight = FontWeight.Bold)
                    if (vm.photos.isEmpty()) Text("No photos selected yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else Text("${vm.photos.size} image(s) ready to process")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pickOut.launch(null) }, modifier = Modifier.weight(1f), enabled = !vm.photoBusy) { Text(if (vm.outUri == null) "Output folder" else "${vm.outName}", maxLines = 1) }
                        Button(onClick = { vm.compressPhotos() }, modifier = Modifier.weight(1f), enabled = vm.photos.isNotEmpty() && vm.outUri != null && !vm.photoBusy) { Text(if (vm.photoBusy) "Working…" else "Compress photos") }
                    }
                    if (vm.photoSummary.isNotBlank()) Text(vm.photoSummary, style = MaterialTheme.typography.bodySmall)
                    if (vm.photoBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (vm.photos.isNotEmpty()) TextButton(onClick = { vm.photos.clear(); vm.photoSummary = "Selection cleared" }, enabled = !vm.photoBusy) { Text("Clear selection") }
                }
            }
        }
        item { Text("More tools", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        item { Text("Open Archive tools for ZIP, ZIP64, 7z, XCL, extraction, lossless metadata optimization and JavaScript cleanup.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun FeatureTile(icon: String, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(icon, color = BrandBlue, style = MaterialTheme.typography.headlineMedium)
            Text(title, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ArchiveHome(vm: MainViewModel, pickFiles: androidx.activity.result.ActivityResultLauncher<Array<String>>, pickFolder: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>, pickOut: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>) {
    val clip = LocalClipboardManager.current
    LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
        item { Text("Archive & file tools", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold); Text("Your existing compression and extraction workspace.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        vm.crash?.let { report -> item { Card { Column(Modifier.padding(12.dp)) { Text("Previous crash report"); Text(report.take(500), style = MaterialTheme.typography.bodySmall); TextButton(onClick = { clip.setText(AnnotatedString(report)) }) { Text("Copy report") }; TextButton(onClick = { vm.dismissCrash() }) { Text("Dismiss") } } } } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button(onClick = { pickFiles.launch(arrayOf("*/*")) }, modifier = Modifier.weight(1f), enabled = !vm.running) { Text("Add files") }; OutlinedButton(onClick = { pickFolder.launch(null) }, modifier = Modifier.weight(1f), enabled = !vm.running) { Text("Add folder") } } }
        item { OutlinedButton(onClick = { pickOut.launch(null) }, modifier = Modifier.fillMaxWidth(), enabled = !vm.running) { Text(if (vm.outUri == null) "Choose output folder" else "Output: ${vm.outName}", maxLines = 1) } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { FilterChip(vm.format == Format.ZIP, { if (!vm.running) vm.format = Format.ZIP }, label = { Text("ZIP64") }); FilterChip(vm.format == Format.SEVENZ, { if (!vm.running) vm.format = Format.SEVENZ }, label = { Text("7z · LZMA2") }) } }
        item { SettingSwitch("Maximum compression", "Slower, higher compression effort; 7z requires temporary storage.", vm.maximum, !vm.running) { vm.maximum = it } }
        item { SettingSwitch("Lossless media metadata optimization", "JPEG, PNG, MP3 and WAV. No media re-encoding.", vm.optimizeMedia, !vm.running) { vm.optimizeMedia = it } }
        item { SettingSwitch("JavaScript cleanup", "Optional content-changing cleanup. Keep off for exact preservation.", vm.cleanJs, !vm.running) { vm.cleanJs = it } }
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.running) { Button(onClick = { if (vm.paused) vm.resume() else vm.pause() }) { Text(if (vm.paused) "Resume" else "Pause") }; OutlinedButton(onClick = { vm.cancel() }) { Text("Cancel") } }
            else { Button(onClick = { vm.start() }, enabled = vm.items.any { !it.done } && vm.outUri != null) { Text("Compress all") }; OutlinedButton(onClick = { vm.extractSelected() }, enabled = vm.items.any { !it.done && it.kind == Kind.ARCHIVE } && vm.outUri != null) { Text("Extract archives") }; TextButton(onClick = { vm.clearDone() }) { Text("Clear done") } }
        } }
        if (vm.running) item { val fraction = if (vm.progressTotal > 0L) (vm.progressBytes.toFloat() / vm.progressTotal).coerceIn(0f, 1f) else 0f; LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth()); Text("${if (vm.progressTotal > 0) "${(fraction * 100).toInt()}%" else "Working"} · ${fmtSize(vm.progressBytes)} · ${fmtSize(vm.speedBytesPerSec)}/s") }
        if (vm.summary.isNotBlank()) item { Text(vm.summary, fontWeight = FontWeight.Bold) }
        items(vm.items, key = { it.id }) { item -> Card(shape = RoundedCornerShape(14.dp)) { Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(item.name, fontWeight = FontWeight.SemiBold); Text("${item.kind.name.lowercase()} · ${item.status}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; if (!vm.running) TextButton(onClick = { vm.remove(item) }) { Text("Remove") } } } }
    }
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Card(shape = RoundedCornerShape(16.dp)) { Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }; Switch(checked, onChange, enabled = enabled) } }
}

@Composable
private fun SettingsPage(vm: MainViewModel) {
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text("Bulk Compressor Ultimate combines photo compression and archive management.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Photo export quality: ${vm.photoQuality}%")
        Text("Output folder: ${if (vm.outName.isBlank()) "Not selected" else vm.outName}")
        Text("Photo compression creates JPEG copies and leaves source photos unchanged.")
        Text("Archive compression supports ZIP64 and 7z output. ZIP-compatible XCL inputs retain their .xcl extension when repacked as ZIP.")
        Text("Offline processing is used for local files selected through Android's document picker.")
    }
}
