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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val scheme = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) { Screen(vm) }
            }
        }
    }
}

@Composable
fun Screen(vm: MainViewModel) {
    val act = LocalContext.current as Activity
    DisposableEffect(vm.running) {
        if (vm.running) act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val askNotif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33) askNotif.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::addFolder)
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.addFiles(uris)
    }
    val pickOut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(vm::setOut)
    }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Bulk Compressor Ultimate", style = MaterialTheme.typography.headlineSmall)
        Text("ZIP64 · 7z · XCL · TAR · GZIP · BZIP2 · XZ", style = MaterialTheme.typography.bodySmall)

        vm.crash?.let { report ->
            val clip = LocalClipboardManager.current
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("The app closed unexpectedly last time. Copy this and send it to me:", style = MaterialTheme.typography.titleSmall)
                    Text(report.take(600), style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { clip.setText(AnnotatedString(report)) }) { Text("Copy") }
                        TextButton(onClick = { vm.dismissCrash() }) { Text("Dismiss") }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { pickFolder.launch(null) }, enabled = !vm.running) { Text("Add folder") }
            Button(onClick = { pickFiles.launch(arrayOf("*/*")) }, enabled = !vm.running) { Text("Add ZIP / XCL / files") }
        }

        OutlinedButton(onClick = { pickOut.launch(null) }, enabled = !vm.running, modifier = Modifier.fillMaxWidth()) {
            Text(if (vm.outUri == null) "Choose output folder" else "Output: ${vm.outName}")
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = vm.format == Format.ZIP,
                onClick = { if (!vm.running) vm.format = Format.ZIP },
                label = { Text("ZIP64") }
            )
            FilterChip(
                selected = vm.format == Format.SEVENZ,
                onClick = { if (!vm.running) vm.format = Format.SEVENZ },
                label = { Text("7z (LZMA2)") }
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = vm.maximum, onCheckedChange = { if (!vm.running) vm.maximum = it })
            Column {
                Text("Maximum compression")
                Text(
                    "Slower, higher compression effort. 7z uses temporary internal storage; allow enough free space.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = vm.optimizeMedia, onCheckedChange = { if (!vm.running) vm.optimizeMedia = it })
            Column {
                Text("Lossless media metadata optimization")
                Text("JPEG, PNG, MP3 and WAV. Removes selected metadata only; does not re-encode media.", style = MaterialTheme.typography.bodySmall)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = vm.cleanJs, onCheckedChange = { if (!vm.running) vm.cleanJs = it })
            Column {
                Text("Optional JavaScript cleanup (not lossless)")
                Text(
                    "Changes .js contents by removing comments and whitespace. Keep OFF to preserve exact original data.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.running) {
                Button(onClick = { if (vm.paused) vm.resume() else vm.pause() }) { Text(if (vm.paused) "Resume" else "Pause") }
                OutlinedButton(onClick = { vm.cancel() }) { Text("Cancel") }
            } else {
                Button(onClick = { vm.start() }, enabled = vm.items.any { !it.done } && vm.outUri != null) {
                    Text("Compress all")
                }
                OutlinedButton(onClick = { vm.extractSelected() }, enabled = vm.items.any { !it.done && it.kind == Kind.ARCHIVE } && vm.outUri != null) { Text("Extract archives") }
                TextButton(onClick = { vm.clearDone() }) { Text("Clear finished") }
            }
        }
        if (vm.running) {
            val fraction = if (vm.progressTotal > 0L) (vm.progressBytes.toFloat() / vm.progressTotal).coerceIn(0f, 1f) else 0f
            if (vm.progressTotal > 0L) LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            val pct = if (vm.progressTotal > 0L) "${(fraction * 100).toInt()}%" else "Working..."
            val speed = if (vm.speedBytesPerSec > 0) " · ${fmtSize(vm.speedBytesPerSec)}/s" else ""
            val eta = vm.etaSeconds?.let { " · ETA ${it / 60}m ${it % 60}s" } ?: ""
            Text("${if (vm.paused) "Paused" else pct} · ${fmtSize(vm.progressBytes)}$speed$eta", style = MaterialTheme.typography.bodySmall)
        }
        if (vm.summary.isNotEmpty()) Text(vm.summary, style = MaterialTheme.typography.titleSmall)

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(vm.items, key = { it.id }) { item ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${item.kind.name.lowercase()} - ${item.status}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (!vm.running) TextButton(onClick = { vm.remove(item) }) { Text("Remove") }
                    }
                }
            }
        }
    }
}
